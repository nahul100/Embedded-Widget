import { check } from 'k6';
import {
  activeWidgetId,
  dashboardGet,
  ensureDashboardSession,
  ensurePerformanceSafety,
  fetchWidgetConfig,
  recordCheck,
  RUN_ID,
  scenarioOptions,
  searchableLeadTerm,
  submitLead,
  syntheticPayload,
} from './common.js';

export const options = scenarioOptions();
let sessionReady = false;
let safetyVerified = false;
let leadSeed;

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
    const loginCheck = check(false, {
      'dedicated performance account can authenticate and select tenant': (passed) => passed,
    });
    recordCheck(loginCheck, 'dashboard_login');
    return;
  }

  if (!leadSeed) {
    const widgetId = activeWidgetId();
    const config = fetchWidgetConfig(widgetId, 'setup_widget_config');
    if (!config) {
      return;
    }
    const payload = syntheticPayload(config, Date.now());
    const searchTerm = searchableLeadTerm(config, payload);
    const idempotencyKey = `${RUN_ID}-dashboard-seed-${__VU}-${Date.now()}`;
    const created = submitLead(widgetId, payload, idempotencyKey, 'dashboard_seed_submission');
    const seedCheck = check(created.response, {
      'synthetic dashboard search seed is created': () => created.passed,
    });
    recordCheck(seedCheck, 'dashboard_seed_submission');
    if (!created.passed) {
      return;
    }
    leadSeed = { id: created.parsed.id, searchTerm };
  }

  const pageSize = Number(__ENV.DASHBOARD_PAGE_SIZE || '100');
  if (![10, 20, 50, 100].includes(pageSize)) {
    throw new Error('DASHBOARD_PAGE_SIZE must be 10, 20, 50, or 100');
  }
  const from = dateOffset(-2);
  const to = dateOffset(1);

  const dashboard = dashboardGet('/dashboard', 'dashboard_home');
  const homeCheck = check(dashboard, {
    'dashboard home renders': (response) => response.status === 200 && response.body.includes('Dashboard'),
  });
  recordCheck(homeCheck, 'dashboard_home');

  const searchPath = leadListPath(leadSeed.searchTerm, pageSize, from, to);
  const leads = dashboardGet(searchPath, 'dashboard_lead_list_filtered');
  const expectedLeadUrl = `/dashboard/submissions/${leadSeed.id}`;
  const resultCheck = check(leads, {
    'search results contain the synthetic lead created by this VU': (response) =>
      response.status === 200
      && response.body.includes('Lead management')
      && response.body.includes(expectedLeadUrl),
  });
  recordCheck(resultCheck, 'dashboard_lead_list_filtered');

  const emptySearch = `PERF_EMPTY_${RUN_ID}_${__VU}_${__ITER}_${Date.now()}`;
  const emptyLeads = dashboardGet(leadListPath(emptySearch, pageSize, from, to), 'dashboard_lead_list_empty');
  const emptyCheck = check(emptyLeads, {
    'nonmatching search shows the empty state': (response) =>
      response.status === 200
      && response.body.includes('No leads match these filters.')
      && !response.body.includes(expectedLeadUrl),
  });
  recordCheck(emptyCheck, 'dashboard_lead_list_empty');

  const nextLink = leads.body.match(/<a\b[^>]*href="([^"]*cursor=[^"]*)"[^>]*>\s*Next\s*<\/a>/i);
  if (nextLink) {
    const nextPath = nextLink[1].replace(/&amp;/g, '&');
    const nextPage = dashboardGet(nextPath, 'dashboard_lead_list_next_page');
    const nextCheck = check(nextPage, {
      'keyset next page renders': (response) =>
        response.status === 200 && response.body.includes('Lead management'),
    });
    recordCheck(nextCheck, 'dashboard_lead_list_next_page');
  } else if (__ENV.DASHBOARD_CURSOR) {
    const cursorPath = leadListPath(leadSeed.searchTerm, pageSize, from, to, __ENV.DASHBOARD_CURSOR);
    const cursorPage = dashboardGet(cursorPath, 'dashboard_lead_list_cursor_page');
    const cursorCheck = check(cursorPage, {
      'configured keyset cursor page renders': (response) => response.status === 200,
    });
    recordCheck(cursorCheck, 'dashboard_lead_list_cursor_page');
  }

  const analytics = dashboardGet(
    `/dashboard/analytics?fromDate=${encodeURIComponent(from)}&toDate=${encodeURIComponent(to)}`,
    'dashboard_analytics_filtered',
  );
  const analyticsCheck = check(analytics, {
    'filtered analytics page renders': (response) => response.status === 200 && response.body.length > 0,
  });
  recordCheck(analyticsCheck, 'dashboard_analytics_filtered');
}

function leadListPath(search, size, fromDate, toDate, cursor) {
  const cursorParam = cursor ? `&cursor=${encodeURIComponent(cursor)}` : '';
  return `/dashboard/submissions?size=${size}&sort=DESC&fromDate=${encodeURIComponent(fromDate)}`
    + `&toDate=${encodeURIComponent(toDate)}&search=${encodeURIComponent(search)}${cursorParam}`;
}

function dateOffset(days) {
  return new Date(Date.now() + days * 24 * 60 * 60 * 1000).toISOString().slice(0, 10);
}
