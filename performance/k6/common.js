import http from 'k6/http';
import { Counter, Rate } from 'k6/metrics';

export const httpStatusFailureRate = new Rate('http_status_failure_rate');
export const customCheckFailureRate = new Rate('custom_check_failure_rate');
export const timeoutRate = new Rate('http_timeout_rate');
export const successfulSubmissionRate = new Rate('successful_submission_rate');
export const createdSubmissions = new Counter('submission_created');
export const replayedSubmissions = new Counter('submission_replayed');

const ENDPOINTS = [
  { name: 'widget_config', env: 'WIDGET_CONFIG' },
  { name: 'lead_submission', env: 'SUBMISSION' },
  { name: 'dashboard_auth', env: 'DASHBOARD_AUTH', setup: true },
  { name: 'dashboard_home', env: 'DASHBOARD_HOME' },
  { name: 'dashboard_leads', env: 'DASHBOARD_LEADS' },
  { name: 'dashboard_analytics', env: 'DASHBOARD_ANALYTICS' },
  { name: 'performance_safety', env: 'PERFORMANCE_SAFETY', setup: true },
  { name: 'setup', env: 'SETUP', setup: true },
];

const SEARCHABLE_FIELDS = new Set([
  'name', 'fullName', 'displayName', 'customerName', 'firstName', 'lastName',
  'email', 'emailAddress', 'phone', 'phoneNumber', 'phone_number', 'telephone',
  'mobileNumber', 'mobile_number', 'mobile', 'contactNumber', 'company',
  'organization', 'subject', 'message', 'details', 'inquiry', 'enquiry', 'comments',
]);

export const BASE_URL = requiredEnv('PERF_BASE_URL').replace(/\/+$/, '');
export const RUN_ID = (__ENV.PERF_RUN_ID || `perf-${Date.now()}`).replace(/[^A-Za-z0-9_-]/g, '-');
if (RUN_ID.length > 40) {
  throw new Error('PERF_RUN_ID must be 40 characters or fewer');
}

validateTarget(BASE_URL);

export const defaultHeaders = {
  Accept: 'application/json, text/html;q=0.9, */*;q=0.8',
};

export function requestParams(route, extra = {}, expectedStatuses = [200]) {
  const endpoint = endpointFor(route);
  return {
    ...extra,
    headers: extra.headers || defaultHeaders,
    tags: { ...extra.tags, route, endpoint },
    responseCallback: http.expectedStatuses(...expectedStatuses),
    timeout: extra.timeout || __ENV.PERF_REQUEST_TIMEOUT || '15s',
  };
}

export function recordResponse(response, route, expectedStatuses = [200]) {
  const tags = { endpoint: endpointFor(route), route };
  const failed = Boolean(response.error_code) || !expectedStatuses.includes(response.status);
  const timedOut = response.error_code === 1050 || /timeout/i.test(response.error || '');
  httpStatusFailureRate.add(failed, tags);
  timeoutRate.add(timedOut, tags);
  return !failed;
}

export function recordCheck(passed, route) {
  customCheckFailureRate.add(!passed, { endpoint: endpointFor(route), route });
  return passed;
}

export function requireEnv(name) {
  const value = __ENV[name];
  if (!value || !value.trim()) {
    throw new Error(`Required environment variable ${name} is missing`);
  }
  return value.trim();
}

export function scenarioOptions() {
  const profile = (__ENV.SCENARIO || 'smoke').toLowerCase();
  const ramp = duration(__ENV.RAMP_UP || '30s', 'RAMP_UP', 15 * 60 * 1000);
  const hold = duration(__ENV.DURATION || '3m', 'DURATION', 4 * 60 * 60 * 1000);
  const vus = integer(__ENV.VUS || '10', 'VUS', 1, 100);
  const maxVus = integer(__ENV.MAX_VUS || String(Math.max(40, vus)), 'MAX_VUS', 1, 100);
  const spikeVus = integer(__ENV.SPIKE_VUS || String(Math.min(100, vus * 5)), 'SPIKE_VUS', 1, 100);

  let scenario;
  switch (profile) {
    case 'smoke':
      scenario = {
        executor: 'ramping-vus',
        startVUs: 0,
        stages: [{ target: 1, duration: '10s' }, { target: 0, duration: '5s' }],
        gracefulRampDown: '10s',
      };
      break;
    case 'load':
      scenario = {
        executor: 'ramping-vus',
        startVUs: 0,
        stages: [{ target: vus, duration: ramp }, { target: vus, duration: hold }, { target: 0, duration: ramp }],
        gracefulRampDown: '10s',
      };
      break;
    case 'stress':
      scenario = {
        executor: 'ramping-vus',
        startVUs: 0,
        stages: [
          { target: Math.max(1, Math.floor(maxVus / 2)), duration: ramp },
          { target: maxVus, duration: ramp },
          { target: maxVus, duration: duration(__ENV.PEAK_DURATION || hold, 'PEAK_DURATION', 4 * 60 * 60 * 1000) },
          { target: 0, duration: ramp },
        ],
        gracefulRampDown: '10s',
      };
      break;
    case 'spike':
      scenario = {
        executor: 'ramping-vus',
        startVUs: 0,
        stages: [
          { target: Math.max(1, Math.floor(vus / 5)), duration: '30s' },
          { target: spikeVus, duration: '5s' },
          { target: spikeVus, duration: '30s' },
          { target: 0, duration: '10s' },
        ],
        gracefulRampDown: '10s',
      };
      break;
    case 'soak':
      scenario = {
        executor: 'ramping-vus',
        startVUs: 0,
        stages: [{ target: vus, duration: ramp }, { target: vus, duration: hold }, { target: 0, duration: ramp }],
        gracefulRampDown: '10s',
      };
      break;
    case 'arrival-rate': {
      const startRate = integer(__ENV.ARRIVAL_START_RATE || '5', 'ARRIVAL_START_RATE', 1, 500);
      const targetRate = integer(__ENV.ARRIVAL_RATE || '25', 'ARRIVAL_RATE', 1, 500);
      const preAllocatedVUs = integer(__ENV.PREALLOCATED_VUS || '50', 'PREALLOCATED_VUS', 1, 500);
      const arrivalMaxVUs = integer(
        __ENV.ARRIVAL_MAX_VUS || String(Math.max(preAllocatedVUs, 100)),
        'ARRIVAL_MAX_VUS',
        preAllocatedVUs,
        1000);
      const timeUnit = __ENV.ARRIVAL_TIME_UNIT || '1s';
      if (!/^[1-9][0-9]*(s|m)$/.test(timeUnit)) {
        throw new Error('ARRIVAL_TIME_UNIT must be a positive number of seconds or minutes, such as 1s or 1m');
      }
      scenario = {
        executor: 'ramping-arrival-rate',
        startRate,
        timeUnit,
        stages: [
          { target: targetRate, duration: ramp },
          { target: targetRate, duration: hold },
          { target: 0, duration: ramp },
        ],
        preAllocatedVUs,
        maxVUs: arrivalMaxVUs,
        gracefulStop: '10s',
      };
      break;
    }
    default:
      throw new Error(`Unknown SCENARIO '${profile}'. Use smoke, load, stress, spike, soak, or arrival-rate.`);
  }

  const defaultP95 = __ENV.TARGET_P95_MS || '500';
  const defaultP90 = __ENV.TARGET_P90_MS || '400';
  const defaultP50 = __ENV.TARGET_P50_MS || '250';
  const maxErrorRate = rateLimit(__ENV.TARGET_HTTP_FAILURE_RATE || '0.01', 'TARGET_HTTP_FAILURE_RATE');
  const maxCheckFailureRate = rateLimit(__ENV.TARGET_CHECK_FAILURE_RATE || '0.01', 'TARGET_CHECK_FAILURE_RATE');
  const maxTimeoutRate = rateLimit(__ENV.TARGET_TIMEOUT_RATE || '0.001', 'TARGET_TIMEOUT_RATE');
  const minCheckRate = rateLimit(__ENV.TARGET_CHECK_RATE || '0.99', 'TARGET_CHECK_RATE');

  const thresholds = {
    http_status_failure_rate: [`rate<${maxErrorRate}`],
    custom_check_failure_rate: [`rate<${maxCheckFailureRate}`],
    checks: [`rate>${minCheckRate}`],
  };
  for (const endpoint of ENDPOINTS) {
    const p50 = positiveNumber(__ENV[`TARGET_${endpoint.env}_P50_MS`] || defaultP50, `TARGET_${endpoint.env}_P50_MS`);
    const p90 = positiveNumber(__ENV[`TARGET_${endpoint.env}_P90_MS`] || defaultP90, `TARGET_${endpoint.env}_P90_MS`);
    const p95 = positiveNumber(__ENV[`TARGET_${endpoint.env}_P95_MS`] || defaultP95, `TARGET_${endpoint.env}_P95_MS`);
    const endpointErrorRate = rateLimit(
      __ENV[`TARGET_${endpoint.env}_HTTP_FAILURE_RATE`] || String(maxErrorRate),
      `TARGET_${endpoint.env}_HTTP_FAILURE_RATE`);
    const endpointCheckRate = rateLimit(
      __ENV[`TARGET_${endpoint.env}_CHECK_FAILURE_RATE`] || String(maxCheckFailureRate),
      `TARGET_${endpoint.env}_CHECK_FAILURE_RATE`);
    const endpointTimeoutRate = rateLimit(
      __ENV[`TARGET_${endpoint.env}_TIMEOUT_RATE`] || String(maxTimeoutRate),
      `TARGET_${endpoint.env}_TIMEOUT_RATE`);
    thresholds[`http_req_duration{endpoint:${endpoint.name}}`] = [
      `p(50)<${p50}`, `p(90)<${p90}`, `p(95)<${p95}`,
    ];
    thresholds[`http_status_failure_rate{endpoint:${endpoint.name}}`] = [`rate<${endpointErrorRate}`];
    thresholds[`custom_check_failure_rate{endpoint:${endpoint.name}}`] = [`rate<${endpointCheckRate}`];
    thresholds[`http_timeout_rate{endpoint:${endpoint.name}}`] = [`rate<${endpointTimeoutRate}`];
    if (!endpoint.setup) {
      const minRps = positiveNumber(__ENV[`MIN_RPS_${endpoint.env}`] || '0', `MIN_RPS_${endpoint.env}`, true);
      if (minRps > 0) {
        thresholds[`http_reqs{endpoint:${endpoint.name}}`] = [`rate>${minRps}`];
      }
    }
  }

  return {
    scenarios: {
      performance: scenario,
    },
    thresholds,
    summaryTrendStats: ['avg', 'min', 'max', 'med', 'p(50)', 'p(90)', 'p(95)'],
    noConnectionReuse: false,
  };
}

export function ensurePerformanceSafety() {
  const expectedTenantId = requireEnv('PERF_TEST_TENANT_ID').toLowerCase();
  const expectedWidgetId = activeWidgetId().toLowerCase();
  const route = 'performance_safety';
  const response = http.get(
    `${BASE_URL}/internal/performance/safety`,
    requestParams(route),
  );
  const report = response.status === 200 && isJson(response) ? response.json() : null;
  const passed = Boolean(report)
    && report.environment === 'dedicated-test'
    && report.databaseVerified === true
    && report.tenantVerified === true
    && report.externalProvidersMocked === true
    && typeof report.databaseName === 'string'
    && /(?:perf|performance)/i.test(report.databaseName)
    && typeof report.databaseServerAddress === 'string'
    && typeof report.tenantId === 'string'
    && report.tenantId.toLowerCase() === expectedTenantId
    && typeof report.tenantSlug === 'string'
    && report.tenantSlug.startsWith('perf-')
    && typeof report.widgetPublicId === 'string'
    && report.widgetPublicId.toLowerCase() === expectedWidgetId
    && (report.aiEnabled === false || report.mockAiProcessingEnabled === true);
  recordResponse(response, route);
  recordCheck(passed, route);
  return passed;
}

export function activeWidgetId() {
  return requireEnv('WIDGET_PUBLIC_ID');
}

export function fetchWidgetConfig(publicId, route = 'public_widget_config') {
  const response = http.get(
    `${BASE_URL}/public/v1/widgets/${encodeURIComponent(publicId)}/config`,
    requestParams(route),
  );
  const parsed = response.status === 200 && isJson(response) ? response.json() : null;
  const passed = response.status === 200
    && parsed
    && Array.isArray(parsed.fields)
    && parsed.fields.length > 0;
  recordResponse(response, route);
  recordCheck(Boolean(passed), route);
  return passed ? response.json() : null;
}

export function syntheticPayload(config, iteration = __ITER) {
  if (!config || !Array.isArray(config.fields) || config.fields.length === 0) {
    throw new Error('Active widget config must contain one or more configured fields');
  }
  const sequence = `${RUN_ID}-${__VU}-${iteration}`;
  const payload = {};
  for (const field of config.fields) {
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

export function searchableLeadTerm(config, payload) {
  const field = config.fields.find((candidate) =>
    SEARCHABLE_FIELDS.has(candidate.name)
      && typeof payload[candidate.name] === 'string'
      && payload[candidate.name].length > 0);
  if (!field) {
    throw new Error('Performance widget must include a configured searchable field from the dashboard field policy');
  }
  return payload[field.name];
}

export function submitLead(publicId, payload, idempotencyKey, route = 'public_lead_submission') {
  const response = http.post(
    `${BASE_URL}/public/v1/widgets/${encodeURIComponent(publicId)}/submissions`,
    JSON.stringify(payload),
    requestParams(route, {
      headers: { ...defaultHeaders, 'Content-Type': 'application/json', 'Idempotency-Key': idempotencyKey },
    }, [201]),
  );
  const parsed = isJson(response) ? response.json() : null;
  const shapeValid = parsed
    && typeof parsed.id === 'string'
    && parsed.status === 'RECEIVED'
    && typeof parsed.submittedAt === 'string';
  const passed = response.status === 201 && Boolean(shapeValid);
  recordResponse(response, route, [201]);
  if (endpointFor(route) === 'lead_submission') {
    const tags = { endpoint: 'lead_submission', route };
    successfulSubmissionRate.add(Boolean(passed), { ...tags, result: 'created' });
    if (passed) {
      createdSubmissions.add(1, tags);
    }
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
    }, [200]),
  );
  const parsed = isJson(response) ? response.json() : null;
  const shapeValid = parsed
    && parsed.id === expectedId
    && parsed.status === 'RECEIVED'
    && typeof parsed.submittedAt === 'string';
  const passed = response.status === 200 && Boolean(shapeValid);
  recordResponse(response, route, [200]);
  if (endpointFor(route) === 'lead_submission') {
    const tags = { endpoint: 'lead_submission', route };
    successfulSubmissionRate.add(Boolean(passed), { ...tags, result: 'replay' });
    if (passed) {
      replayedSubmissions.add(1, tags);
    }
  }
  return passed;
}

export function submitConcurrentDuplicates(publicId, payload, idempotencyKey, requestCount) {
  const route = 'public_lead_submission_concurrent_duplicate';
  const url = `${BASE_URL}/public/v1/widgets/${encodeURIComponent(publicId)}/submissions`;
  const body = JSON.stringify(payload);
  const requests = Array.from({ length: requestCount }, () => ({
    method: 'POST',
    url,
    body,
    params: requestParams(route, {
      headers: { ...defaultHeaders, 'Content-Type': 'application/json', 'Idempotency-Key': idempotencyKey },
    }, [200, 201]),
  }));
  const responses = http.batch(requests);
  const parsedResponses = responses.map((response) => {
    recordResponse(response, route, [200, 201]);
    const parsed = isJson(response) ? response.json() : null;
    const shapeValid = parsed
      && typeof parsed.id === 'string'
      && parsed.status === 'RECEIVED'
      && typeof parsed.submittedAt === 'string';
    if (response.status === 201 && shapeValid) {
      createdSubmissions.add(1, { route });
    } else if (response.status === 200 && shapeValid) {
      replayedSubmissions.add(1, { route });
    }
    const responsePassed = [200, 201].includes(response.status) && Boolean(shapeValid);
    successfulSubmissionRate.add(responsePassed, {
      endpoint: 'lead_submission',
      route,
      result: response.status === 201 ? 'created' : 'replay',
    });
    return { status: response.status, parsed, shapeValid: Boolean(shapeValid) };
  });
  const created = parsedResponses.filter((item) => item.status === 201);
  const replays = parsedResponses.filter((item) => item.status === 200);
  const sameSubmission = parsedResponses.length === requestCount
    && created.length === 1
    && parsedResponses.every((item) => item.shapeValid && item.parsed.id === created[0].parsed.id);
  const passed = created.length === 1 && replays.length === requestCount - 1 && sameSubmission;
  recordCheck(passed, route);
  return { passed, submissionId: created[0]?.parsed.id };
}

export function ensureDashboardSession() {
  const email = requireEnv('PERF_TEST_EMAIL');
  const password = requireEnv('PERF_TEST_PASSWORD');
  const tenantId = requireEnv('PERF_TEST_TENANT_ID');
  const loginPage = http.get(`${BASE_URL}/login`, requestParams('dashboard_login_page'));
  const csrf = loginPage.status === 200 ? csrfToken(loginPage.body) : null;
  const loginPagePassed = loginPage.status === 200 && Boolean(csrf);
  recordResponse(loginPage, 'dashboard_login_page');
  recordCheck(loginPagePassed, 'dashboard_login_page');
  if (!loginPagePassed) {
    return false;
  }

  const login = http.post(
    `${BASE_URL}/login`,
    { email, password, _csrf: csrf },
    requestParams('dashboard_login', { redirects: 5 }, [200, 302, 303]),
  );
  const loginPassed = login.status === 200 && login.url.includes('/dashboard');
  recordResponse(login, 'dashboard_login', [200, 302, 303]);
  recordCheck(loginPassed, 'dashboard_login');
  if (!loginPassed) {
    return false;
  }

  const refreshedLoginPage = http.get(`${BASE_URL}/login`, requestParams('dashboard_csrf_refresh'));
  const tenantCsrf = refreshedLoginPage.status === 200 ? csrfToken(refreshedLoginPage.body) : null;
  recordResponse(refreshedLoginPage, 'dashboard_csrf_refresh');
  recordCheck(Boolean(tenantCsrf), 'dashboard_csrf_refresh');
  if (!tenantCsrf) {
    return false;
  }
  const selectedTenant = http.post(
    `${BASE_URL}/tenant/select`,
    { tenantId, _csrf: tenantCsrf },
    requestParams('dashboard_select_tenant', { redirects: 5 }, [200, 302, 303]),
  );
  const selectionPassed = selectedTenant.status === 200 && selectedTenant.url.includes('/dashboard');
  recordResponse(selectedTenant, 'dashboard_select_tenant', [200, 302, 303]);
  recordCheck(selectionPassed, 'dashboard_select_tenant');
  return selectionPassed;
}

export function dashboardGet(path, route, params = {}) {
  const response = http.get(`${BASE_URL}${path}`, requestParams(route, params));
  const passed = response.status === 200 && !response.url.includes('/login');
  recordResponse(response, route);
  recordCheck(passed, route);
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

function endpointFor(route) {
  if (route.startsWith('setup_') || route === 'dashboard_seed_submission') {
    return 'setup';
  }
  if (route.startsWith('performance_safety')) {
    return 'performance_safety';
  }
  if (route.startsWith('public_widget_config') || route.startsWith('e2e_public_widget_config')) {
    return 'widget_config';
  }
  if (route.startsWith('public_lead_submission')) {
    return 'lead_submission';
  }
  if (route.startsWith('dashboard_login')
      || route.startsWith('dashboard_csrf')
      || route.startsWith('dashboard_select_tenant')) {
    return 'dashboard_auth';
  }
  if (route.includes('dashboard_home')) {
    return 'dashboard_home';
  }
  if (route.includes('dashboard_lead_list') || route.includes('dashboard_leads')) {
    return 'dashboard_leads';
  }
  if (route.includes('dashboard_analytics')) {
    return 'dashboard_analytics';
  }
  return 'setup';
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
