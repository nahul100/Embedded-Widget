import { check } from 'k6';
import {
  activeWidgetId,
  ensurePerformanceSafety,
  fetchWidgetConfig,
  recordCheck,
  replayLead,
  scenarioOptions,
  submitConcurrentDuplicates,
  submitLead,
  syntheticPayload,
  RUN_ID,
} from './common.js';

export const options = scenarioOptions();

const DUPLICATE_RATE = Number(__ENV.DUPLICATE_RATE || '0.1');
const CONCURRENT_DUPLICATE_RATE = Number(__ENV.CONCURRENT_DUPLICATE_RATE || '0.05');
const CONCURRENT_DUPLICATE_REQUESTS = Number(__ENV.CONCURRENT_DUPLICATE_REQUESTS || '2');
if (!Number.isFinite(DUPLICATE_RATE) || DUPLICATE_RATE < 0 || DUPLICATE_RATE > 1
    || !Number.isFinite(CONCURRENT_DUPLICATE_RATE)
    || CONCURRENT_DUPLICATE_RATE < 0
    || CONCURRENT_DUPLICATE_RATE > 1
    || DUPLICATE_RATE + CONCURRENT_DUPLICATE_RATE > 1) {
  throw new Error('DUPLICATE_RATE and CONCURRENT_DUPLICATE_RATE must each be between 0 and 1 and sum to at most 1');
}
if (!Number.isInteger(CONCURRENT_DUPLICATE_REQUESTS)
    || CONCURRENT_DUPLICATE_REQUESTS < 2
    || CONCURRENT_DUPLICATE_REQUESTS > 6) {
  throw new Error('CONCURRENT_DUPLICATE_REQUESTS must be an integer from 2 to 6');
}

let cachedConfig;
let cachedWidgetId;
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

  if (!cachedWidgetId) {
    cachedWidgetId = activeWidgetId();
    cachedConfig = fetchWidgetConfig(cachedWidgetId, 'setup_widget_config');
    if (!cachedConfig) {
      return;
    }
  }

  const payload = syntheticPayload(cachedConfig);
  const idempotencyKey = `${RUN_ID}-${__VU}-${__ITER}-${Date.now()}-${Math.random().toString(36).slice(2, 10)}`;
  if (Math.random() < CONCURRENT_DUPLICATE_RATE) {
    const concurrent = submitConcurrentDuplicates(
      cachedWidgetId,
      payload,
      idempotencyKey,
      CONCURRENT_DUPLICATE_REQUESTS);
    const concurrentCheck = check(concurrent, {
      'concurrent duplicates create once and replay the same submission': (result) => result.passed,
    });
    recordCheck(concurrentCheck, 'public_lead_submission_concurrent_duplicate');
    return;
  }

  const created = submitLead(cachedWidgetId, payload, idempotencyKey);
  const createCheck = check(created.response, {
    'new synthetic lead is created with response body': () => created.passed,
  });
  recordCheck(createCheck, 'public_lead_submission');
  if (!created.passed || Math.random() >= DUPLICATE_RATE) {
    return;
  }

  const replayed = replayLead(cachedWidgetId, payload, idempotencyKey, created.parsed.id);
  const replayCheck = check(replayed, {
    'duplicate idempotency key replays the original lead': (passed) => passed,
  });
  recordCheck(replayCheck, 'public_lead_submission_replay');
}
