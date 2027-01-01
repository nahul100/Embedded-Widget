# k6 performance suite

The suite measures public widget configuration, lead submission, authenticated
Thymeleaf dashboard routes, and an end-to-end workflow. Every script first calls the
performance-only safety endpoint. It refuses to generate load unless the application
confirms its database identity, configured performance tenant, active widget, mocked
providers, and AI setting.

Use synthetic data and a dedicated environment only. Do not run these scripts against
production, a production database, or a tenant with real customer data. No Docker or
Testcontainers are required.

## Scenarios and scripts

- `k6/public-widget.js`: active, inactive, nonexistent, or mixed
  `GET /public/v1/widgets/{publicId}/config` requests.
- `k6/lead-submission.js`: payloads derived from the active widget configuration,
  unique idempotency keys, optional sequential replays, and concurrent duplicate-key
  batches (one create response and replay responses for the same submission).
- `k6/dashboard.js`: safety check, CSRF form login, tenant selection, a synthetic lead
  seed, dashboard home, lead search with a result-ID assertion, a separate empty-state
  search, pagination when available, and analytics.
- `k6/scenarios.js`: end-to-end login, widget config, submission, replay, search result
  assertion, empty-state assertion, and analytics.
- `k6/common.js`: workload profiles, endpoint-tagged metrics, synthetic payloads,
  dashboard CSRF handling, and safety handshake.

The dashboard lead-search test requires at least one configured widget field whose
name is searchable by the existing dashboard field policy. It submits every configured
field, including optional fields, using valid synthetic values, then searches for the
exact generated value and checks for that submission's detail link. Empty-state search
uses a unique `PERF_EMPTY_...` term that is not generated for submitted leads.

Each script can create submission data. Names, telephone values, and messages are
synthetic; email addresses use `example.test`. Values include `PERF_TEST` or the
sanitized run ID. Set `PERF_RUN_ID` to identify a batch of records. The suite does not
delete data automatically; clean up only run-tagged records in the dedicated test
tenant using an approved maintenance process.

## Safe environment setup

### 1. Provision a separate PostgreSQL database

Use a locally installed PostgreSQL service or a separately managed non-production
instance. Create a database and role dedicated to performance tests. Do not reuse the
development, staging-with-real-data, or production database. The performance database
must carry the exact PostgreSQL database comment shown below; the app checks this
marker, the actual connected database name, and the actual server address before
Flyway migrates:

```sql
CREATE DATABASE widget_perf;
COMMENT ON DATABASE widget_perf IS 'flyrank-performance-v1';
SELECT inet_server_addr();
```

Create a dedicated database role with the privileges needed by Flyway and the
application. Give it a performance-marked name such as `widget_perf_app`. Keep its
password in a secret manager or the current shell, never in the repository. Record the
numeric address returned by the PostgreSQL server; the app requires it in
`PERF_DB_ALLOWED_SERVER_ADDRESSES`.

### 2. Provision the performance tenant and widget

Before starting the `performance` profile, provision a dedicated tenant and active
widget in that database with the existing approved organization/widget provisioning
process. The tenant slug must start with `perf-`. Record that tenant UUID and active
widget public UUID. The app deliberately refuses to finish startup unless both records
exist, match configuration, and belong together.

Keep the tenant free of customer data. AI must be disabled for it by default. If
mocked AI processing is explicitly needed, enable `PERF_MOCK_AI_ENABLED=true`; the
application's safety endpoint and the k6 handshake allow enabled tenant AI only when
that mock is active.

### 3. Run the application with the performance profile

The `performance` Spring profile:

- requires explicit datasource credentials and approved database instance/name/user;
- validates the effective datasource and Flyway URLs after property precedence;
- verifies the connected PostgreSQL database name, numeric server address, and
  `flyrank-performance-v1` database comment before migration;
- verifies the configured tenant ID/`perf-` slug and active widget before marking the
  deployment safe;
- excludes the production OpenAI, SMTP, and webhook provider beans and injects local
  no-network sink/mock providers instead;
- routes email and webhook work to local no-network sinks and requires mocked AI for
  any enabled AI processing.

No OpenAI, SMTP, or webhook credentials are required by this profile. In addition,
configure the host/cloud egress policy to allow the app only to reach the approved
PostgreSQL endpoint. Provider replacement is an application safeguard, not a
substitute for deployment-level network egress restrictions. Restrict access to the
performance app and its `/internal/performance/safety` endpoint to the test network.

Example PowerShell setup (use the real, approved dedicated test values):

```powershell
$env:SPRING_PROFILES_ACTIVE = "performance"
$env:PERF_ENVIRONMENT = "dedicated-test"
$env:PERF_DB_JDBC_URL = "jdbc:postgresql://db.perf.internal:5432/widget_perf?currentSchema=public"
$env:PERF_DB_USERNAME = "widget_perf_app"
$env:PERF_DB_PASSWORD = "<secret from your secret manager>"
$env:PERF_DB_ALLOWED_USER = "widget_perf_app"
$env:PERF_DB_ALLOWED_INSTANCE = "db.perf.internal:5432"
$env:PERF_DB_ALLOWED_NAME = "widget_perf"
$env:PERF_DB_ALLOWED_SERVER_ADDRESSES = "10.40.2.15"
$env:PERF_TEST_TENANT_ID = "00000000-0000-4000-8000-000000000003"
$env:PERF_TEST_TENANT_SLUG = "perf-k6"
$env:WIDGET_PUBLIC_ID = "00000000-0000-4000-8000-000000000001"
$env:PERF_MOCK_AI_ENABLED = "false"

mvn -f .\widget-platform\pom.xml spring-boot:run
```

The database URL and allowlisted instance/name/user must match; Flyway must resolve to
the same database and role. Overrides such as `SPRING_DATASOURCE_URL`,
`SPRING_DATASOURCE_HIKARI_JDBC_URL`, JNDI datasource configuration, or
`SPRING_FLYWAY_URL` that point elsewhere make startup fail. `PERF_DB_ALLOWED_NAME`
and `PERF_DB_ALLOWED_USER` must identify performance resources, and the connected
server address and database comment are checked against the actual PostgreSQL instance
before migration.

After startup, verify the safety report from the dedicated test host:

```powershell
Invoke-RestMethod "$env:PERF_BASE_URL/internal/performance/safety"
```

It must report `databaseVerified`, `tenantVerified`, and
`externalProvidersMocked` as `true`, and show the expected tenant and widget IDs. Do
not continue if startup fails or the report differs. The scripts make the same
verification before generating traffic; `PERF_*_SAFE` acknowledgment flags are not
used as safety proof.

### 4. Configure k6

Install k6 from the official instructions at
<https://grafana.com/docs/k6/latest/set-up/install-k6/>. Set these values in the
PowerShell session or a secret manager. The explicit target allowlist is an additional
guard; unlike the app safety report, it does not prove database isolation.

```powershell
$env:PERF_ENVIRONMENT = "dedicated-test"
$env:PERF_BASE_URL = "https://perf.example.test:8443"
$env:PERF_ALLOWED_TARGETS = "perf.example.test:8443"
$env:PERF_TEST_TENANT_ID = "00000000-0000-4000-8000-000000000003"
$env:WIDGET_PUBLIC_ID = "00000000-0000-4000-8000-000000000001"
$env:INACTIVE_WIDGET_PUBLIC_ID = "00000000-0000-4000-8000-000000000002"
$env:PERF_TEST_EMAIL = "k6-owner@example.test"
$env:PERF_TEST_PASSWORD = "<secret from your secret manager>"
$env:PERF_RUN_ID = "perf-2027-01-01-a"
```

The app origin must exactly match `PERF_ALLOWED_TARGETS`, including its port. Remote
targets must use HTTPS and a host labeled for test/performance/staging/QA/development;
production-like host labels and arbitrary remote hosts are rejected. The k6 safety
handshake additionally requires the app's verified database and tenant report. Never
add a production origin to the allowlist.

Dashboard scripts need the dedicated OWNER/ADMIN account and tenant above. The
dashboard and end-to-end scripts also create synthetic leads to verify search, so they
require the same safe app and mocked-provider setup as submission tests.

## Workload configuration

| Variable | Default | Meaning |
|---|---:|---|
| `SCENARIO` | `smoke` | `smoke`, `load`, `stress`, `spike`, `soak`, or `arrival-rate` |
| `VUS` | `10` | VUs for load/soak; 1–100 |
| `MAX_VUS` | `40` | Stress peak VUs; 1–100 |
| `SPIKE_VUS` | `min(100, VUS * 5)` | Spike peak; 1–100 |
| `RAMP_UP` | `30s` | Ramp duration; max 15m |
| `DURATION` | `3m` | Load/soak hold or arrival-rate hold; max 4h |
| `PEAK_DURATION` | `DURATION` | Sustained stress peak; max 4h |
| `ARRIVAL_START_RATE` | `5` | Starting iterations per `ARRIVAL_TIME_UNIT` |
| `ARRIVAL_RATE` | `25` | Target iterations per `ARRIVAL_TIME_UNIT` |
| `ARRIVAL_TIME_UNIT` | `1s` | Arrival rate unit, e.g. `1s` or `1m` |
| `PREALLOCATED_VUS` | `50` | VUs reserved before arrival-rate run, 1–500 |
| `ARRIVAL_MAX_VUS` | `max(PREALLOCATED_VUS, 100)` | Upper VU limit for arrival-rate run, up to 1000 |
| `PERF_REQUEST_TIMEOUT` | `15s` | Request timeout |
| `WIDGET_CASE` | `mix` | `active`, `inactive`, `missing`, or `mix` for public-widget script |
| `INACTIVE_WIDGET_PUBLIC_ID` | — | Required for inactive/mix case |
| `DUPLICATE_RATE` | `0.1` | Portion of created leads to replay sequentially |
| `CONCURRENT_DUPLICATE_RATE` | `0.05` | Portion of iterations using truly concurrent duplicate requests |
| `CONCURRENT_DUPLICATE_REQUESTS` | `2` | Simultaneous identical requests, 2–6 |
| `DASHBOARD_PAGE_SIZE` | `100` | Dashboard page size: 10, 20, 50, or 100 |
| `DASHBOARD_CURSOR` | — | Optional cursor to exercise a second keyset page |
| `PERF_RUN_ID` | generated | Run label embedded in synthetic data |

`DUPLICATE_RATE + CONCURRENT_DUPLICATE_RATE` must not exceed 1. Concurrent duplicate
checks use `http.batch` with the same payload and idempotency key and expect exactly one
`201 Created`, the remaining responses as `200 OK`, and the same submission ID in all
responses, matching the API's actual create/replay contract.

## Separate profile commands

Run one profile at a time, beginning with smoke. These examples use lead submission so
the business endpoint is the principal workload:

```powershell
k6 run --env SCENARIO=smoke .\performance\k6\lead-submission.js

$env:VUS = "20"; $env:RAMP_UP = "1m"; $env:DURATION = "5m"
k6 run --env SCENARIO=load .\performance\k6\lead-submission.js

$env:MAX_VUS = "60"; $env:PEAK_DURATION = "3m"; $env:RAMP_UP = "1m"
k6 run --env SCENARIO=stress .\performance\k6\lead-submission.js

$env:VUS = "10"; $env:SPIKE_VUS = "50"
k6 run --env SCENARIO=spike .\performance\k6\lead-submission.js

$env:VUS = "10"; $env:RAMP_UP = "1m"; $env:DURATION = "1h"
k6 run --env SCENARIO=soak .\performance\k6\lead-submission.js
```

The controlled arrival-rate profile uses `ramping-arrival-rate`; the rate is workflow
iterations per unit, not raw HTTP requests. For a submission-focused run, each normal
iteration performs one new submission (with optional duplicate traffic):

```powershell
$env:ARRIVAL_START_RATE = "5"; $env:ARRIVAL_RATE = "25"
$env:PREALLOCATED_VUS = "50"; $env:ARRIVAL_MAX_VUS = "100"
$env:RAMP_UP = "1m"; $env:DURATION = "5m"
k6 run --env SCENARIO=arrival-rate .\performance\k6\lead-submission.js
```

The public-widget, dashboard, and end-to-end scripts accept the same five basic
profiles (`smoke`, `load`, `stress`, `spike`, `soak`). For example:

```powershell
k6 run --env SCENARIO=smoke .\performance\k6\public-widget.js
k6 run --env SCENARIO=load .\performance\k6\dashboard.js
k6 run --env SCENARIO=stress .\performance\k6\scenarios.js
```

Use `WIDGET_CASE=active`, `inactive`, or `missing` for individual public-config cases;
`mix` covers all three. Every configured endpoint and route has a stable k6 tag.

## Metrics and thresholds

Requests carry an `endpoint` tag and a finer `route` tag. The principal endpoint groups
are widget config, lead submission, dashboard auth/setup, dashboard home, dashboard
leads, dashboard analytics, performance safety, and other setup requests.

- **Latency percentiles:** built-in `http_req_duration{endpoint:...}` reports p50, p90,
  and p95 independently per endpoint group.
- **Request rate:** built-in `http_reqs{endpoint:...}` reports request rate for each
  endpoint group. Optional `MIN_RPS_*` thresholds apply only to business endpoint
  groups; setup/authentication traffic is excluded from those minimums.
- **HTTP failures:** `http_status_failure_rate{endpoint:...}` counts transport errors
  and status codes outside each request's declared contract. The built-in
  `http_req_failed` also uses the request-specific expected-status callback. Expected
  404 responses for inactive/missing widgets and expected 200 replay responses are not
  classified as HTTP failures.
- **Custom checks:** `custom_check_failure_rate{endpoint:...}` counts failed response
  shape, workflow, and assertion checks recorded by the scripts. It is separate from
  HTTP status failures and the built-in `checks` rate.
- **Timeouts:** `http_timeout_rate{endpoint:...}` tracks k6 timeout failures by
  endpoint.
- **Submission counts:** `submission_created`, `submission_replayed`, and
  `successful_submission_rate` describe the submission/replay workload.

Latency thresholds can be set globally with `TARGET_P50_MS`, `TARGET_P90_MS`, and
`TARGET_P95_MS`, or per endpoint using the corresponding prefix, such as
`TARGET_SUBMISSION_P95_MS`, `TARGET_DASHBOARD_LEADS_P95_MS`, or
`TARGET_WIDGET_CONFIG_P90_MS`. Failure-rate limits are configurable with
`TARGET_HTTP_FAILURE_RATE`, `TARGET_CHECK_FAILURE_RATE`, and `TARGET_TIMEOUT_RATE`,
with endpoint-specific overrides such as `TARGET_SUBMISSION_HTTP_FAILURE_RATE`.
Optional minimum rates use `MIN_RPS_SUBMISSION`, `MIN_RPS_WIDGET_CONFIG`,
`MIN_RPS_DASHBOARD_HOME`, `MIN_RPS_DASHBOARD_LEADS`, and
`MIN_RPS_DASHBOARD_ANALYTICS`.

Defaults are preliminary test targets (p50 < 250 ms, p90 < 400 ms, p95 < 500 ms,
HTTP/check failure < 1%, timeout < 0.1%, checks > 99%); they are not production SLAs.
Set targets from an agreed baseline and environment capacity. No global latency
threshold merges setup with business traffic; each endpoint group has separate
percentiles. The arrival-rate executor schedules iterations; inspect endpoint-tagged
`http_reqs` for actual request rates, especially when duplicate traffic is enabled.

When diagnosing a run, inspect k6 output alongside server logs, JVM/GC data, database
pool and lock metrics, and PostgreSQL query statistics. Begin with smoke, raise load
gradually, and stop if the dedicated test environment shows unsafe resource use.
