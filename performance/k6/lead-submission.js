import { check } from 'k6';
import {
  activeWidgetId,
  fetchWidgetConfig,
  replayLead,
  requireSubmissionSafety,
  scenarioOptions,
  submitLead,
  syntheticPayload,
  RUN_ID,
} from './common.js';

export const options = scenarioOptions();
requireSubmissionSafety();

const DUPLICATE_RATE = Number(__ENV.DUPLICATE_RATE || '0.1');
if (!Number.isFinite(DUPLICATE_RATE) || DUPLICATE_RATE < 0 || DUPLICATE_RATE > 1) {
  throw new Error('DUPLICATE_RATE must be a number from 0 to 1');
}

let cachedConfig;
let cachedWidgetId;

export default function () {
  if (!cachedWidgetId) {
    cachedWidgetId = activeWidgetId();
    cachedConfig = fetchWidgetConfig(cachedWidgetId);
    if (!cachedConfig) {
      return;
    }
  }

  const payload = syntheticPayload(cachedConfig);
  const idempotencyKey = `${RUN_ID}-${__VU}-${__ITER}-${Date.now()}-${Math.random().toString(36).slice(2, 10)}`;
  const created = submitLead(cachedWidgetId, payload, idempotencyKey);
  check(created.response, {
    'new synthetic lead is created with response body': () => created.passed,
  });
  if (!created.passed || Math.random() >= DUPLICATE_RATE) {
    return;
  }

  const replayed = replayLead(cachedWidgetId, payload, idempotencyKey, created.parsed.id);
  check(replayed, {
    'duplicate idempotency key replays the original lead': (passed) => passed,
  });
}
