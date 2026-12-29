import { check } from 'k6';
import {
  dashboardGet,
  ensureDashboardSession,
  scenarioOptions,
} from './common.js';

export const options = scenarioOptions();
let sessionReady = false;

export default function () {
  if (!sessionReady) {
    sessionReady = ensureDashboardSession();
  }
  if (!sessionReady) {
    check(false, { 'dedicated performance account can authenticate and select tenant': (passed) => passed });
    return;
  }

  const today = new Date().toISOString().slice(0, 10);
  const from = __ENV.FILTER_FROM_DATE || today;
  const to = __ENV.FILTER_TO_DATE || today;
  const search = encodeURIComponent(__ENV.DASHBOARD_SEARCH || 'PERF_TEST');
  const pageSize = Number(__ENV.DASHBOARD_PAGE_SIZE || '20');
  if (![10, 20, 50, 100].includes(pageSize)) {
    throw new Error('DASHBOARD_PAGE_SIZE must be 10, 20, 50, or 100');
  }

  const dashboard = dashboardGet('/dashboard', 'dashboard_home');
  check(dashboard, { 'dashboard home returns HTML': (response) => response.status === 200 });

  const leads = dashboardGet(
    `/dashboard/submissions?size=${pageSize}&sort=DESC&fromDate=${encodeURIComponent(from)}&toDate=${encodeURIComponent(to)}&search=${search}`,
    'dashboard_lead_list_filtered',
  );
  const listingPassed = leads.status === 200 && leads.body.includes('Lead management');
  check(leads, {
    'filtered lead listing renders': (response) => response.status === 200 && response.body.includes('Lead management'),
  });
  if (listingPassed) {
    const nextLink = leads.body.match(/<a\b[^>]*href="([^"]*cursor=[^"]*)"[^>]*>\s*Next\s*<\/a>/i);
    if (nextLink) {
      const nextPath = nextLink[1].replace(/&amp;/g, '&');
      const nextPage = dashboardGet(nextPath, 'dashboard_lead_list_next_page');
      check(nextPage, {
        'keyset next page renders': (response) => response.status === 200 && response.body.includes('Lead management'),
      });
    } else if (__ENV.DASHBOARD_CURSOR) {
      const cursorPage = dashboardGet(
        `/dashboard/submissions?cursor=${encodeURIComponent(__ENV.DASHBOARD_CURSOR)}&size=${pageSize}&sort=DESC&fromDate=${encodeURIComponent(from)}&toDate=${encodeURIComponent(to)}&search=${search}`,
        'dashboard_lead_list_cursor_page',
      );
      check(cursorPage, {
        'configured keyset cursor page renders': (response) => response.status === 200,
      });
    }
  }

  const analytics = dashboardGet(
    `/dashboard/analytics?fromDate=${encodeURIComponent(from)}&toDate=${encodeURIComponent(to)}`,
    'dashboard_analytics_filtered',
  );
  check(analytics, {
    'filtered analytics page renders': (response) => response.status === 200 && response.body.length > 0,
  });
}
