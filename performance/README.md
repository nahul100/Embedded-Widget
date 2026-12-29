# k6 performance suite

This suite exercises the platform's public widget configuration and submission APIs,
plus authenticated Thymeleaf dashboard pages. It is designed for an explicitly
provisioned **dedicated performance environment**, not production. No application or
database production settings are changed by these scripts.

## What is tested

- `k6/public-widget.js`: `GET /public/v1/widgets/{publicId}/config`. `WIDGET_CASE`
  selects an active widget (expects 200), inactive widget (expects 404), nonexistent
  widget (expects 404), or a deterministic mix of the three.
- `k6/lead-submission.js`: fetches the active public configuration once per VU, creates
  a synthetic payload from its required fields, submits with unique idempotency keys,
  and optionally replays the same key using `DUPLICATE_RATE`.
- `k6/dashboard.js`: GETs `/login`, extracts the rendered CSRF token, performs the
  form-login flow, refreshes the CSRF token after authentication, selects the configured
  tenant, then requests `/dashboard`, filtered `/dashboard/submissions`, and filtered
  `/dashboard/analytics`.
- `k6/scenarios.js`: end-to-end dashboard login/tenant selection, public config read,
  new submission, idempotent replay, lead listing, and analytics.
- `k6/common.js`: shared safe-target validation, scenario profiles, payload generation,
  authentication, and metrics.

All required form fields are generated from the widget's current public config. Names
and phone numbers are synthetic; email values use `example.test`. Text fields include a
`PERF_TEST` marker or a `Perf Tester <run-id>` value, and generated emails begin with
`perf-<run-id>`. Set `PERF_RUN_ID` to identify a run. The suite does not
automatically delete data; clean up only those run-tagged rows in the dedicated test
tenant using your normal approved maintenance process.

## Safety prerequisites

1. Install k6 using the official instructions at <https://grafana.com/docs/k6/latest/set-up/install-k6/>.
2. Deploy the application to a dedicated test/performance environment and provision:
   - one active test widget and its public UUID;
   - one inactive test widget and its public UUID if running inactive/mixed cases;
   - a dedicated OWNER or ADMIN performance account and its verified active tenant UUID.
3. Keep AI disabled for that tenant. Mock or disable email/webhook delivery and verify
   the worker configuration cannot contact live external providers. Submission scripts
   refuse to initialize unless both `PERF_AI_DISABLED=YES` and
   `PERF_EXTERNAL_SIDE_EFFECTS_SAFE=YES` are explicitly set.
4. `PERF_BASE_URL` must exactly match an authority in `PERF_ALLOWED_TARGETS`, including
   its port. The target must also be acknowledged as `PERF_ENVIRONMENT=dedicated-test`. A host
   must be loopback or contain a `test`, `perf`, `stage`, `qa`, or `dev` label; obvious
   production-like labels are rejected. Non-loopback HTTP is rejected. Prefer HTTPS for
   any remote environment. The allowlist is a human-operated safety gate, not proof that
   a target is non-production: verify the app and database environment before each run.
   Never put production addresses in the allowlist.
5. Do not point the performance app at a production database. Use isolated database
   credentials and data. Avoid running multiple high-load profiles concurrently.

## Configuration

Required for every run:

| Variable | Meaning |
|---|---|
| `PERF_ENVIRONMENT` | Must be `dedicated-test` |
| `PERF_BASE_URL` | Application origin, for example `https://perf.example.test:8443` |
| `PERF_ALLOWED_TARGETS` | Comma-separated exact `host:port` values approved for this run |
| `WIDGET_PUBLIC_ID` | UUID for an active test widget |

Required for dashboard scripts:

| Variable | Meaning |
|---|---|
| `PERF_TEST_EMAIL` | Dedicated OWNER/ADMIN account email |
| `PERF_TEST_PASSWORD` | Dedicated test account password; never store in these scripts |
| `PERF_TEST_TENANT_ID` | Tenant UUID the account belongs to |

Required for submission scripts:

| Variable | Meaning |
|---|---|
| `PERF_AI_DISABLED` | Must be `YES` after AI analysis is disabled for this tenant |
| `PERF_EXTERNAL_SIDE_EFFECTS_SAFE` | Must be `YES` after notification delivery is mocked or disabled |

Optional:

| Variable | Default | Meaning |
|---|---:|---|
| `SCENARIO` | `smoke` | `smoke`, `load`, `stress`, `spike`, or `soak` |
| `VUS` | `10` | Load/soak virtual users; maximum 100 |
| `MAX_VUS` | `40` | Stress profile peak; maximum 100 |
| `SPIKE_VUS` | `min(100, VUS * 5)` | Spike peak; maximum 100 |
| `DURATION` | `3m` | Load/soak hold time; maximum 4h |
| `RAMP_UP` | `30s` | Load/stress/soak ramp duration; maximum 15m |
| `WIDGET_CASE` | `mix` | Public widget: `active`, `inactive`, `missing`, or `mix` |
| `INACTIVE_WIDGET_PUBLIC_ID` | — | Required for inactive/mix public widget cases |
| `DUPLICATE_RATE` | `0.1` | Fraction from 0 to 1 of new submissions to immediately replay |
| `DASHBOARD_PAGE_SIZE` | `20` | Page size: 10, 20, 50, or 100; follows a rendered Next link when available |
| `DASHBOARD_CURSOR` | — | Optional cursor to exercise a second keyset page when no Next link exists |
| `PERF_RUN_ID` | generated | Run label used in synthetic values |
| `PERF_REQUEST_TIMEOUT` | `15s` | Per-request timeout |
| `TARGET_P50_MS` | `250` | Preliminary response-time target |
| `TARGET_P90_MS` | `400` | Preliminary response-time target |
| `TARGET_P95_MS` | `500` | Preliminary response-time target |
| `TARGET_ERROR_RATE` | `0.01` | Maximum custom request error rate |
| `TARGET_TIMEOUT_RATE` | `0.001` | Maximum HTTP timeout rate |
| `TARGET_CHECK_RATE` | `0.99` | Minimum k6 check pass rate |
| `MIN_REQUESTS_PER_SECOND` | `0` | Optional minimum throughput threshold; zero disables it |
| `FILTER_FROM_DATE`, `FILTER_TO_DATE` | today | Dashboard date range (`YYYY-MM-DD`) |
| `DASHBOARD_SEARCH` | `PERF_TEST` | Search term for filtered dashboard requests |

## Example: PowerShell setup and runs

Run commands from the repository root. Set secrets only in the current shell or a
secret manager; do not commit them.

```powershell
$env:PERF_ENVIRONMENT = "dedicated-test"
$env:PERF_BASE_URL = "https://perf.example.test:8443"
$env:PERF_ALLOWED_TARGETS = "perf.example.test:8443"
$env:WIDGET_PUBLIC_ID = "00000000-0000-4000-8000-000000000001"
$env:INACTIVE_WIDGET_PUBLIC_ID = "00000000-0000-4000-8000-000000000002"
$env:PERF_TEST_EMAIL = "k6-owner@example.test"
$env:PERF_TEST_PASSWORD = "<secret from your secret manager>"
$env:PERF_TEST_TENANT_ID = "00000000-0000-4000-8000-000000000003"
$env:PERF_AI_DISABLED = "YES"
$env:PERF_EXTERNAL_SIDE_EFFECTS_SAFE = "YES"
$env:PERF_RUN_ID = "perf-2026-12-30-a"

k6 run .\performance\k6\public-widget.js
k6 run .\performance\k6\lead-submission.js
k6 run .\performance\k6\dashboard.js
k6 run .\performance\k6\scenarios.js
```

Choose a workload for any script:

```powershell
$env:SCENARIO = "load"
$env:VUS = "20"
$env:DURATION = "5m"
$env:RAMP_UP = "1m"
k6 run .\performance\k6\lead-submission.js

$env:SCENARIO = "stress"
$env:MAX_VUS = "60"
k6 run .\performance\k6\dashboard.js

$env:SCENARIO = "spike"
$env:SPIKE_VUS = "50"
k6 run .\performance\k6\public-widget.js

$env:SCENARIO = "soak"
$env:VUS = "10"
$env:DURATION = "1h"
k6 run .\performance\k6\scenarios.js
```

For active/inactive/missing endpoint coverage, use `WIDGET_CASE=mix`. For a single
case, set `WIDGET_CASE=active`, `inactive`, or `missing`. `DUPLICATE_RATE` defaults to
`0.1`; set it to `0` to disable duplicate requests. Every run creates data;
the safety checks intentionally do not reset or delete tenant data.

## Metrics and preliminary targets

Each run reports k6's `http_req_duration` p50/p90/p95, `http_reqs` request rate,
`http_req_failed`, custom `request_error_rate`, and `http_timeout_rate`. Submission
tests additionally report `submission_created`, `submission_replayed`, and
`successful_submission_rate`. k6's `checks` rate includes status, response structure,
and workflow checks.

Initial thresholds (p50 < 250 ms, p90 < 400 ms, p95 < 500 ms, custom errors < 1%,
timeouts < 0.1%, checks > 99%) are **preliminary test targets**, not production SLAs or
capacity guarantees. Set thresholds from measured environment baselines and agreed
service objectives. `http_reqs` includes auth and config requests as well as the
business endpoint in flows that exercise those steps. Compare endpoint-specific route
tags and submission counters for workload interpretation.

## Interpreting outcomes

- A failed threshold means the run did not meet its configured target; it is not by
  itself proof of a production incident.
- `request_error_rate` counts unexpected HTTP statuses and failed request/response
  assertions. Expected 404s for inactive/nonexistent widget cases are not errors.
- `http_timeout_rate` isolates timeout responses. Also inspect `http_req_failed`,
  connection errors, server logs, JVM/GC data, database pool/lock metrics, and
  PostgreSQL query statistics.
- Submission requests can stress persistence, outbox writes, and rate limiting even
  with external providers mocked. Respect test-environment capacity and stop the run if
  errors or resource use exceed the environment's safety limits.
- Run one profile at a time, begin with smoke, and increase load gradually. Stress,
  spike, and soak are intentionally bounded to 100 VUs and a 4-hour hold.
