# Deployment verification checklist

## Before deployment

- [ ] Confirm the release artifact, Java runtime, and `prod` profile.
- [ ] Review the migration diff, compatibility with the current and previous application versions, lock behavior, and expected duration.
- [ ] Confirm production secrets are present in the external secret store; no secret is in source control, build output, startup arguments, or logs.
- [ ] Confirm PostgreSQL connectivity, role privileges, TLS/network policy, and pool budget across all replicas.
- [ ] Complete a PostgreSQL backup and validate its checksum/archive listing. Confirm the off-site copy and recovery procedure are available.
- [ ] Confirm `SERVER_FORWARD_HEADERS_STRATEGY` is `NONE`, or verify trusted proxy header stripping/rewriting and restrict direct app access.
- [ ] Verify `OPENAI_MODEL` and configured token prices; zero prices intentionally prevent unpriced provider calls.
- [ ] Confirm public widget CORS remains credential-free and no authenticated API is included in permissive CORS.
- [ ] Confirm monitoring credentials/roles are restricted and operational endpoints are not publicly reachable.

## Rollout

- [ ] Deploy with `SPRING_PROFILES_ACTIVE=prod` and production secrets injected externally.
- [ ] Confirm startup reports the intended profile and that Flyway validation/migration completes without exposing configuration values.
- [ ] Confirm the application exits non-zero on missing mandatory settings or invalid datasource/schema configuration.
- [ ] Verify the production pool settings and calculated aggregate connections remain within the PostgreSQL budget.
- [ ] Verify graceful termination with a platform termination grace period longer than the configured 30-second shutdown phase.
- [ ] Verify HTTPS, secure session cookies, CSP, referrer policy, and edge HSTS behavior.

## After deployment

- [ ] `/actuator/health/liveness` reports `UP` without requiring PostgreSQL.
- [ ] `/actuator/health/readiness` reports `UP` only when PostgreSQL is available.
- [ ] Verify unauthenticated callers cannot access metrics and ordinary dashboard users cannot access protected Actuator endpoints; only `ROLE_MONITORING` can.
- [ ] Verify login/logout, CSRF-protected dashboard behavior, tenant-scoped dashboard access, and a public widget configuration/submission flow.
- [ ] Confirm outbox and AI workers process an eligible non-sensitive canary or observe expected worker metrics without exposing tenant/user identifiers.
- [ ] Review sanitized JSON logs and correlation IDs; confirm there are no passwords, tokens, SQL parameters, or lead payloads.
- [ ] Record release version, migration state, backup reference, rollout time, and any manual verification still outstanding.
