# Test suite

## PostgreSQL integration setup

Integration tests run Flyway against a dedicated PostgreSQL database whose name ends in
`_test`. They require `TEST_DB_URL`, `TEST_DB_USERNAME`, and `TEST_DB_PASSWORD`; the
test profile has no fallback to the development datasource. The test initializer rejects
the production-default `widget_platform` database and a database matching `DB_NAME`.
Use an isolated database that can be cleared and recreated independently.

In PowerShell, set the connection values for the test process:

```powershell
$env:TEST_DB_URL = "jdbc:postgresql://localhost:5432/widget_platform_test"
$env:TEST_DB_USERNAME = "your-test-user"
$env:TEST_DB_PASSWORD = "your-test-password"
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
  tokenizer and pricing snapshots, and dashboard field-display policy.
- **Integration:** Flyway-backed submission validation/idempotency and transactional
  outbox rollback; notification worker retry/concurrency; AI analysis, retries, budget
  reservations, recovery, fencing, heartbeat and historical backfill; dashboard
  tenant-scoped filters, cursor pagination, analytics, detail views and CSV; user
  registration/onboarding, login/logout, widget management and public configuration.
- **Security:** member/owner role checks, active-tenant selection, and tenant-scoped
  dashboard behavior. AI, email, and webhook providers are mocked in workflow tests.

The suite exercises PostgreSQL JSONB and locking through the real integration tests.
It does not test live third-party AI, SMTP, or webhook services; those calls are
intentionally mocked. Tests requiring the dedicated database cannot be verified until
the three `TEST_DB_*` variables point to a provisioned test database.
