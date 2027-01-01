import { check } from 'k6';
import {
  activeWidgetId,
  dashboardGet,
  ensureDashboardSession,
  ensurePerformanceSafety,
  fetchWidgetConfig,
  isJson,
  recordCheck,
  replayLead,
  RUN_ID,
  scenarioOptions,
  searchableLeadTerm,
  submitLead,
  syntheticPayload,
} from './common.js';

export const options = scenarioOptions();
let cachedConfig;
let cachedWidgetId;
let sessionReady = false;
let safetyVerified = false;

export default function () {
  if (!safetyVerified) {
    safetyVerified = ensurePerformanceSafety();
    check(safetyVerified, {
      'performance deployment confirms isolated database and tenant': (passed) => passed,
    });
    if (!safetyVerified) {
      return;
    }
  }

  if (!sessionReady) {
    sessionReady = ensureDashboardSession();
  }
  if (!sessionReady) {
    const loginCheck = check(false, { 'dashboard test account is ready': (passed) => passed });
    recordCheck(loginCheck, 'dashboard_login');
    return;
  }

  if (!cachedWidgetId) {
    cachedWidgetId = activeWidgetId();
    cachedConfig = fetchWidgetConfig(cachedWidgetId, 'setup_widget_config');
    if (!cachedConfig) {
      return;
    }
  }

  const configResponse = dashboardGet(
    `/public/v1/widgets/${encodeURIComponent(cachedWidgetId)}/config`,
    'e2e_public_widget_config',
  );
  const configCheck = check(configResponse, {
    'public widget configuration is valid': (response) =>
      response.status === 200
      && isJson(response)
      && Array.isArray(response.json('fields'))
      && response.json('fields').length > 0,
  });
  recordCheck(configCheck, 'e2e_public_widget_config');
  if (!configCheck) {
    return;
  }

  const payload = syntheticPayload(cachedConfig);
  const searchTerm = searchableLeadTerm(cachedConfig, payload);
  const idempotencyKey = `${RUN_ID}-e2e-${__VU}-${__ITER}-${Date.now()}-${Math.random().toString(36).slice(2, 10)}`;
  const created = submitLead(cachedWidgetId, payload, idempotencyKey);
  const createCheck = check(created.response, {
    'synthetic lead submission is created': () => created.passed,
  });
  recordCheck(createCheck, 'public_lead_submission');
  if (!created.passed) {
    return;
  }

  const replayCheck = check(
    replayLead(cachedWidgetId, payload, idempotencyKey, created.parsed.id),
    { 'idempotency replay returns the original lead': (passed) => passed },
  );
  recordCheck(replayCheck, 'public_lead_submission_replay');

  const from = dateOffset(-2);
  const to = dateOffset(1);
  const leads = dashboardGet(
    leadListPath(searchTerm, from, to),
    'dashboard_lead_list_filtered',
  );
  const expectedLeadUrl = `/dashboard/submissions/${created.parsed.id}`;
  const searchCheck = check(leads, {
    'search results contain the newly submitted lead': (response) =>
      response.status === 200
      && response.body.includes('Lead management')
      && response.body.includes(expectedLeadUrl),
  });
  recordCheck(searchCheck, 'dashboard_lead_list_filtered');

  const emptySearch = `PERF_EMPTY_${RUN_ID}_${__VU}_${__ITER}_${Date.now()}`;
  const emptyLeads = dashboardGet(
    leadListPath(emptySearch, from, to),
    'dashboard_lead_list_empty',
  );
  const emptyCheck = check(emptyLeads, {
    'nonmatching search shows the empty state': (response) =>
      response.status === 200
      && response.body.includes('No leads match these filters.')
      && !response.body.includes(expectedLeadUrl),
  });
  recordCheck(emptyCheck, 'dashboard_lead_list_empty');

  const analytics = dashboardGet(
    `/dashboard/analytics?fromDate=${encodeURIComponent(from)}&toDate=${encodeURIComponent(to)}`,
    'dashboard_analytics_filtered',
  );
  const analyticsCheck = check(analytics, {
    'dashboard analytics renders': (response) => response.status === 200,
  });
  recordCheck(analyticsCheck, 'dashboard_analytics_filtered');
}

function leadListPath(search, fromDate, toDate) {
  return `/dashboard/submissions?size=100&sort=DESC&fromDate=${encodeURIComponent(fromDate)}`
    + `&toDate=${encodeURIComponent(toDate)}&search=${encodeURIComponent(search)}`;
}

function dateOffset(days) {
  return new Date(Date.now() + days * 24 * 60 * 60 * 1000).toISOString().slice(0, 10);
}
