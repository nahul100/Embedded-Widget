# Test suite

## PostgreSQL integration setup

Integration tests run Flyway against a dedicated PostgreSQL database. They require
`TEST_DB_URL`, `TEST_DB_USERNAME`, `TEST_DB_PASSWORD`, `TEST_DB_ALLOWED_INSTANCES`,
and `TEST_DB_ALLOWED_NAMES`. The allowlists contain comma-separated exact values:
instances use `host:port` (IPv6 uses `[address]:port`), and names are exact database
names. The effective datasource and Flyway URLs must both be allowlisted and must
target the same database. The test profile has no fallback to the development
datasource. Use an isolated database that can be cleared and recreated independently.

In PowerShell, set the connection values for the test process:

```powershell
$env:TEST_DB_URL = "jdbc:postgresql://localhost:5432/widget_platform_test"
$env:TEST_DB_USERNAME = "your-test-user"
$env:TEST_DB_PASSWORD = "your-test-password"
$env:TEST_DB_ALLOWED_INSTANCES = "localhost:5432"
$env:TEST_DB_ALLOWED_NAMES = "widget_platform_test"
.\mvnw.cmd test
```

Run the commands from `widget-platform`. Surefire runs all tagged tests in the normal
Maven `test` lifecycle. Select a category with
`.\mvnw.cmd '-Dtest.groups=unit' test`,
`.\mvnw.cmd '-Dtest.groups=integration' test`, or
`.\mvnw.cmd '-Dtest.groups=security' test`. Integration and security tests require the
dedicated database.

## Coverage

- **Unit:** AI result normalization/validation, PII-aware enquiry extraction, model
  tokenizer and pricing snapshots, dashboard field-display policy, and PostgreSQL test
  datasource allowlist/override protection; correlation-ID filtering and bounded
  submission, notification, and AI metrics.
- **Integration:** Flyway-backed submission validation/idempotency and transactional
  outbox rollback; notification worker retry/concurrency; AI analysis, retries, budget
  reservations, recovery, fencing, heartbeat and historical backfill; dashboard
  tenant-scoped filters, cursor pagination, analytics, detail views and CSV; user
  registration/onboarding, login/logout, widget management and public configuration;
  Actuator liveness/readiness, PostgreSQL health, and endpoint access restrictions.
- **Security:** member/owner role checks, active-tenant selection, and tenant-scoped
  dashboard behavior. AI, email, and webhook providers are mocked in every integration
  test context.

The suite exercises PostgreSQL JSONB and locking through the real integration tests.
It does not test live third-party AI, SMTP, or webhook services; those calls are
intentionally mocked. Tests requiring the dedicated database cannot be verified until
the connection variables and both allowlists point to a provisioned test database.
