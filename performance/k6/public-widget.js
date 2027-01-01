import http from 'k6/http';
import { check } from 'k6';
import {
  BASE_URL,
  activeWidgetId,
  ensurePerformanceSafety,
  isJson,
  recordCheck,
  recordResponse,
  requestParams,
  requireEnv,
  scenarioOptions,
} from './common.js';

export const options = scenarioOptions();
const CASE = (__ENV.WIDGET_CASE || 'mix').toLowerCase();

if (!['active', 'inactive', 'missing', 'mix'].includes(CASE)) {
  throw new Error('WIDGET_CASE must be active, inactive, missing, or mix');
}
if (CASE === 'inactive' || CASE === 'mix') {
  requireEnv('INACTIVE_WIDGET_PUBLIC_ID');
}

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

  const missingId = '00000000-0000-4000-8000-000000000000';
  const selectedCase = CASE === 'mix'
    ? ['active', 'inactive', 'missing'][(__VU + __ITER) % 3]
    : CASE;
  const activeId = selectedCase === 'active' ? activeWidgetId() : null;
  const inactiveId = selectedCase === 'inactive' ? requireEnv('INACTIVE_WIDGET_PUBLIC_ID') : null;
  const publicId = selectedCase === 'active'
    ? activeId
    : selectedCase === 'inactive'
      ? inactiveId
      : missingId;
  const expectedStatus = selectedCase === 'active' ? 200 : 404;
  const route = `public_widget_config_${selectedCase}`;
  const response = http.get(
    `${BASE_URL}/public/v1/widgets/${encodeURIComponent(publicId)}/config`,
    requestParams(route, {}, [expectedStatus]),
  );
  let shapeValid = selectedCase !== 'active';
  if (selectedCase === 'active' && response.status === 200 && isJson(response)) {
    const config = response.json();
    shapeValid = typeof config.title === 'string'
      && Array.isArray(config.fields)
      && config.fields.length > 0;
  }
  recordResponse(response, route, [expectedStatus]);
  check(response, {
    [`${selectedCase} widget config returns ${expectedStatus}`]: (res) => res.status === expectedStatus,
    'active config contains title and fields': (res) => selectedCase !== 'active' || shapeValid,
  });
  recordCheck(shapeValid, route);
}
