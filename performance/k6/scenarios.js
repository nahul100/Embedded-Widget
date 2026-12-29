import { check } from 'k6';
import {
  activeWidgetId,
  dashboardGet,
  ensureDashboardSession,
  fetchWidgetConfig,
  isJson,
  replayLead,
  requireSubmissionSafety,
  scenarioOptions,
  submitLead,
  syntheticPayload,
  RUN_ID,
} from './common.js';

export const options = scenarioOptions();
requireSubmissionSafety();
let cachedConfig;
let cachedWidgetId;
let sessionReady = false;

export default function () {
  if (!sessionReady) {
    sessionReady = ensureDashboardSession();
  }
  if (!sessionReady) {
    check(false, { 'dashboard test account is ready': (passed) => passed });
    return;
  }

  if (!cachedWidgetId) {
    cachedWidgetId = activeWidgetId();
    cachedConfig = fetchWidgetConfig(cachedWidgetId);
    if (!cachedConfig) {
      return;
    }
  }

  const config = dashboardGet(
    `/public/v1/widgets/${encodeURIComponent(cachedWidgetId)}/config`,
    'e2e_public_widget_config',
  );
  check(config, {
    'public widget configuration is available': (response) =>
      response.status === 200 && isJson(response) && Array.isArray(response.json('fields')),
  });
  if (config.status !== 200) {
    return;
  }

  const payload = syntheticPayload(cachedConfig);
  const key = `${RUN_ID}-e2e-${__VU}-${__ITER}-${Date.now()}-${Math.random().toString(36).slice(2, 10)}`;
  const created = submitLead(cachedWidgetId, payload, key);
  check(created.response, { 'submission is created': () => created.passed });
  if (!created.passed) {
    return;
  }

  const duplicate = replayLead(cachedWidgetId, payload, key, created.parsed.id);
  check(duplicate, { 'idempotent replay returns same lead': (passed) => passed });

  const leads = dashboardGet(
    `/dashboard/submissions?size=20&sort=DESC&search=${encodeURIComponent('PERF_TEST')}`,
    'e2e_dashboard_leads',
  );
  check(leads, {
    'dashboard list renders synthetic lead query': (response) =>
      response.status === 200 && response.body.includes('Lead management'),
  });

  const analytics = dashboardGet('/dashboard/analytics', 'e2e_dashboard_analytics');
  check(analytics, { 'dashboard analytics renders': (response) => response.status === 200 });
}
