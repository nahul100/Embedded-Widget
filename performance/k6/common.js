import http from 'k6/http';
import { Counter, Rate } from 'k6/metrics';

export const requestErrors = new Rate('request_error_rate');
export const timeoutRate = new Rate('http_timeout_rate');
export const successfulSubmissionRate = new Rate('successful_submission_rate');
export const createdSubmissions = new Counter('submission_created');
export const replayedSubmissions = new Counter('submission_replayed');

export const BASE_URL = requiredEnv('PERF_BASE_URL').replace(/\/+$/, '');
export const RUN_ID = (__ENV.PERF_RUN_ID || `perf-${Date.now()}`).replace(/[^A-Za-z0-9_-]/g, '-');
if (RUN_ID.length > 40) {
  throw new Error('PERF_RUN_ID must be 40 characters or fewer');
}

validateTarget(BASE_URL);

export const defaultHeaders = {
  Accept: 'application/json, text/html;q=0.9, */*;q=0.8',
};

const expectedStatuses = http.expectedStatuses(200, 201, 302, 303, 304, 404);

export function requestParams(route, extra = {}) {
  return {
    headers: defaultHeaders,
    tags: { route },
    responseCallback: expectedStatuses,
    timeout: __ENV.PERF_REQUEST_TIMEOUT || '15s',
    ...extra,
  };
}

export function recordResponse(response, passed, route) {
  const timedOut = response.error_code === 1050 || /timeout/i.test(response.error || '');
  requestErrors.add(!passed, { route });
  timeoutRate.add(timedOut, { route });
  return passed;
}

export function requireEnv(name) {
  const value = __ENV[name];
  if (!value || !value.trim()) {
    throw new Error(`Required environment variable ${name} is missing`);
  }
  return value.trim();
}

export function requireSubmissionSafety() {
  if (__ENV.PERF_AI_DISABLED !== 'YES') {
    throw new Error('Set PERF_AI_DISABLED=YES only after disabling AI analysis for the performance tenant');
  }
  if (__ENV.PERF_EXTERNAL_SIDE_EFFECTS_SAFE !== 'YES') {
    throw new Error('Set PERF_EXTERNAL_SIDE_EFFECTS_SAFE=YES only after email/webhook delivery is mocked or disabled');
  }
}

export function scenarioOptions() {
  const profile = (__ENV.SCENARIO || 'smoke').toLowerCase();
  const ramp = duration(__ENV.RAMP_UP || '30s', 'RAMP_UP', 15 * 60 * 1000);
  const hold = duration(__ENV.DURATION || '3m', 'DURATION', 4 * 60 * 60 * 1000);
  const vus = integer(__ENV.VUS || '10', 'VUS', 1, 100);
  const maxVus = integer(__ENV.MAX_VUS || String(Math.max(40, vus)), 'MAX_VUS', 1, 100);
  const spikeVus = integer(__ENV.SPIKE_VUS || String(Math.min(100, vus * 5)), 'SPIKE_VUS', 1, 100);

  let stages;
  switch (profile) {
    case 'smoke':
      stages = [{ target: 1, duration: '10s' }, { target: 0, duration: '5s' }];
      break;
    case 'load':
      stages = [{ target: vus, duration: ramp }, { target: vus, duration: hold }, { target: 0, duration: ramp }];
      break;
    case 'stress':
      stages = [
        { target: Math.max(1, Math.floor(maxVus / 2)), duration: ramp },
        { target: maxVus, duration: ramp },
        { target: 0, duration: ramp },
      ];
      break;
    case 'spike':
      stages = [
        { target: Math.max(1, Math.floor(vus / 5)), duration: '30s' },
        { target: spikeVus, duration: '5s' },
        { target: spikeVus, duration: '30s' },
        { target: 0, duration: '10s' },
      ];
      break;
    case 'soak':
      stages = [{ target: vus, duration: ramp }, { target: vus, duration: hold }, { target: 0, duration: ramp }];
      break;
    default:
      throw new Error(`Unknown SCENARIO '${profile}'. Use smoke, load, stress, spike, or soak.`);
  }

  const p95 = positiveNumber(__ENV.TARGET_P95_MS || '500', 'TARGET_P95_MS');
  const p90 = positiveNumber(__ENV.TARGET_P90_MS || '400', 'TARGET_P90_MS');
  const p50 = positiveNumber(__ENV.TARGET_P50_MS || '250', 'TARGET_P50_MS');
  const maxErrorRate = rateLimit(__ENV.TARGET_ERROR_RATE || '0.01', 'TARGET_ERROR_RATE');
  const maxTimeoutRate = rateLimit(__ENV.TARGET_TIMEOUT_RATE || '0.001', 'TARGET_TIMEOUT_RATE');
  const minCheckRate = rateLimit(__ENV.TARGET_CHECK_RATE || '0.99', 'TARGET_CHECK_RATE');
  const minRps = positiveNumber(__ENV.MIN_REQUESTS_PER_SECOND || '0', 'MIN_REQUESTS_PER_SECOND', true);

  const thresholds = {
    http_req_duration: [`p(50)<${p50}`, `p(90)<${p90}`, `p(95)<${p95}`],
    request_error_rate: [`rate<${maxErrorRate}`],
    http_timeout_rate: [`rate<${maxTimeoutRate}`],
    checks: [`rate>${minCheckRate}`],
  };
  if (minRps > 0) {
    thresholds.http_reqs = [`rate>${minRps}`];
  }

  return {
    scenarios: {
      performance: {
        executor: 'ramping-vus',
        startVUs: 0,
        stages,
        gracefulRampDown: '10s',
      },
    },
    thresholds,
    summaryTrendStats: ['avg', 'min', 'max', 'med', 'p(50)', 'p(90)', 'p(95)'],
    noConnectionReuse: false,
  };
}

export function activeWidgetId() {
  return requireEnv('WIDGET_PUBLIC_ID');
}

export function fetchWidgetConfig(publicId) {
  const route = 'public_widget_config';
  const response = http.get(
    `${BASE_URL}/public/v1/widgets/${encodeURIComponent(publicId)}/config`,
    requestParams(route),
  );
  const parsed = response.status === 200 && isJson(response) ? response.json() : null;
  const passed = response.status === 200
    && parsed
    && Array.isArray(parsed.fields)
    && parsed.fields.length > 0;
  recordResponse(response, Boolean(passed), route);
  return passed ? response.json() : null;
}

export function syntheticPayload(config, iteration = __ITER) {
  if (!config || !Array.isArray(config.fields) || config.fields.length === 0) {
    throw new Error('Active widget config must contain one or more configured fields');
  }
  const sequence = `${RUN_ID}-${__VU}-${iteration}`;
  const payload = {};
  for (const field of config.fields) {
    if (!field.required) {
      continue;
    }
    const name = String(field.name);
    const normalized = name.toLowerCase();
    switch (field.type) {
      case 'email':
        payload[name] = `perf-${sequence}@example.test`;
        break;
      case 'tel':
        payload[name] = `+1555${String(__VU).padStart(2, '0')}${String(iteration).padStart(5, '0')}`;
        break;
      case 'select':
        if (!Array.isArray(field.options) || field.options.length === 0) {
          throw new Error(`Required select field '${name}' has no configured options`);
        }
        payload[name] = field.options[0];
        break;
      case 'textarea':
        payload[name] = `PERF_TEST ${sequence}: synthetic lead enquiry`;
        break;
      case 'text':
        payload[name] = normalized.includes('email')
          ? `perf-${sequence}@example.test`
          : normalized.includes('phone') || normalized.includes('tel')
            ? `+1555${String(__VU).padStart(2, '0')}${String(iteration).padStart(5, '0')}`
            : normalized.includes('name')
            ? `Perf Tester ${sequence}`
              : `PERF_TEST ${sequence}`;
        break;
      default:
        throw new Error(`Unsupported configured widget field type '${field.type}'`);
    }
  }
  return payload;
}

export function submitLead(publicId, payload, idempotencyKey) {
  const route = 'public_lead_submission';
  const response = http.post(
    `${BASE_URL}/public/v1/widgets/${encodeURIComponent(publicId)}/submissions`,
    JSON.stringify(payload),
    requestParams(route, {
      headers: { ...defaultHeaders, 'Content-Type': 'application/json', 'Idempotency-Key': idempotencyKey },
    }),
  );
  const parsed = isJson(response) ? response.json() : null;
  const passed = response.status === 201
    && parsed
    && typeof parsed.id === 'string'
    && parsed.status === 'RECEIVED'
    && typeof parsed.submittedAt === 'string';
  recordResponse(response, Boolean(passed), route);
  successfulSubmissionRate.add(Boolean(passed), { route, result: 'created' });
  if (passed) {
    createdSubmissions.add(1, { route });
  }
  return { response, parsed, passed };
}

export function replayLead(publicId, payload, idempotencyKey, expectedId) {
  const route = 'public_lead_submission_replay';
  const response = http.post(
    `${BASE_URL}/public/v1/widgets/${encodeURIComponent(publicId)}/submissions`,
    JSON.stringify(payload),
    requestParams(route, {
      headers: { ...defaultHeaders, 'Content-Type': 'application/json', 'Idempotency-Key': idempotencyKey },
    }),
  );
  const parsed = isJson(response) ? response.json() : null;
  const passed = response.status === 200
    && parsed
    && parsed.id === expectedId
    && parsed.status === 'RECEIVED'
    && typeof parsed.submittedAt === 'string';
  recordResponse(response, Boolean(passed), route);
  successfulSubmissionRate.add(Boolean(passed), { route, result: 'replay' });
  if (passed) {
    replayedSubmissions.add(1, { route });
  }
  return passed;
}

export function ensureDashboardSession() {
  const email = requireEnv('PERF_TEST_EMAIL');
  const password = requireEnv('PERF_TEST_PASSWORD');
  const tenantId = requireEnv('PERF_TEST_TENANT_ID');
  const loginPage = http.get(`${BASE_URL}/login`, requestParams('dashboard_login_page'));
  const csrf = loginPage.status === 200 ? csrfToken(loginPage.body) : null;
  const loginPagePassed = loginPage.status === 200 && Boolean(csrf);
  recordResponse(loginPage, loginPagePassed, 'dashboard_login_page');
  if (!loginPagePassed) {
    return false;
  }

  const login = http.post(
    `${BASE_URL}/login`,
    { email, password, _csrf: csrf },
    requestParams('dashboard_login', { redirects: 5 }),
  );
  const loginPassed = login.status === 200 && login.url.includes('/dashboard');
  recordResponse(login, loginPassed, 'dashboard_login');
  if (!loginPassed) {
    return false;
  }

  const refreshedLoginPage = http.get(`${BASE_URL}/login`, requestParams('dashboard_csrf_refresh'));
  const tenantCsrf = refreshedLoginPage.status === 200 ? csrfToken(refreshedLoginPage.body) : null;
  recordResponse(refreshedLoginPage, Boolean(tenantCsrf), 'dashboard_csrf_refresh');
  if (!tenantCsrf) {
    return false;
  }
  const selectedTenant = http.post(
    `${BASE_URL}/tenant/select`,
    { tenantId, _csrf: tenantCsrf },
    requestParams('dashboard_select_tenant', { redirects: 5 }),
  );
  const selectionPassed = selectedTenant.status === 200 && selectedTenant.url.includes('/dashboard');
  recordResponse(selectedTenant, selectionPassed, 'dashboard_select_tenant');
  return selectionPassed;
}

export function dashboardGet(path, route, params = {}) {
  const response = http.get(`${BASE_URL}${path}`, requestParams(route, params));
  const passed = response.status === 200 && !response.url.includes('/login');
  recordResponse(response, passed, route);
  return response;
}

export function isJson(response) {
  try {
    return response.json() !== null;
  } catch (_) {
    return false;
  }
}

function csrfToken(html) {
  if (!html) {
    return null;
  }
  const match = html.match(/name=["']_csrf["'][^>]*value=["']([^"']+)["']/i)
    || html.match(/value=["']([^"']+)["'][^>]*name=["']_csrf["']/i);
  return match ? match[1] : null;
}

function validateTarget(baseUrl) {
  if (__ENV.PERF_ENVIRONMENT !== 'dedicated-test') {
    throw new Error('Set PERF_ENVIRONMENT=dedicated-test to acknowledge this is not production');
  }
  const match = baseUrl.match(/^https?:\/\/([^/?#]+)\/?$/i);
  if (!match || match[1].includes('@')) {
    throw new Error('PERF_BASE_URL must be an absolute HTTP(S) URL without embedded credentials');
  }
  const authority = match[1].toLowerCase();
  const host = authority.replace(/:\d+$/, '').replace(/^\[|\]$/g, '');
  if (/(^|[.-])(prod|production|live)([.-]|$)/i.test(host)) {
    throw new Error('Production-like hosts are forbidden performance targets');
  }
  const loopback = /^(localhost|127\.0\.0\.1|::1)$/i.test(host);
  const testHost = /(^|[.-])(test|testing|perf|performance|stage|staging|qa|dev|development)([-.]|$)/i.test(host);
  if (!loopback && !testHost) {
    throw new Error('Target host must identify a dedicated test/performance environment');
  }
  const allowed = requireEnv('PERF_ALLOWED_TARGETS')
    .split(',')
    .map((value) => value.trim().toLowerCase())
    .filter(Boolean);
  if (allowed.length === 0 || !allowed.includes(authority)) {
    throw new Error('PERF_BASE_URL authority must exactly match an entry in PERF_ALLOWED_TARGETS');
  }
  if (!/:\d+$/.test(authority) && !/^\[[^\]]+\]:\d+$/.test(authority)) {
    throw new Error('PERF_BASE_URL must include an explicit port');
  }
  const port = Number(authority.slice(authority.lastIndexOf(':') + 1));
  if (!Number.isInteger(port) || port < 1 || port > 65535) {
    throw new Error('PERF_BASE_URL port must be between 1 and 65535');
  }
  if (baseUrl.startsWith('http://') && !loopback) {
    throw new Error('Non-loopback performance targets must use HTTPS');
  }
}

function requiredEnv(name) {
  const value = __ENV[name];
  if (!value || !value.trim()) {
    throw new Error(`Required environment variable ${name} is missing`);
  }
  return value.trim();
}

function integer(value, name, min, max) {
  const parsed = Number(value);
  if (!Number.isInteger(parsed) || parsed < min || parsed > max) {
    throw new Error(`${name} must be an integer from ${min} to ${max}`);
  }
  return parsed;
}

function positiveNumber(value, name, allowZero = false) {
  const parsed = Number(value);
  if (!Number.isFinite(parsed) || parsed < 0 || (!allowZero && parsed === 0)) {
    throw new Error(`${name} must be ${allowZero ? 'non-negative' : 'greater than zero'}`);
  }
  return parsed;
}

function rateLimit(value, name) {
  const parsed = positiveNumber(value, name, true);
  if (parsed > 1) {
    throw new Error(`${name} must be between 0 and 1`);
  }
  return parsed;
}

function duration(value, name, maxMs) {
  const match = String(value).match(/^(\d+(?:\.\d+)?)(s|m|h)$/);
  if (!match) {
    throw new Error(`${name} must be a positive duration such as 30s, 2m, or 1h`);
  }
  const amount = Number(match[1]);
  const multiplier = match[2] === 's' ? 1000 : match[2] === 'm' ? 60000 : 3600000;
  const total = amount * multiplier;
  if (total <= 0 || total > maxMs) {
    throw new Error(`${name} exceeds the allowed duration`);
  }
  return value;
}
