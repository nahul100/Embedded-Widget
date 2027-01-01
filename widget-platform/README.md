# Widget Platform deployment notes

## Production profile

Activate the `prod` profile only when deploying with externalized configuration. The application fails before creating the application context if any required value below is missing or blank. Supply secrets through the deployment platform's secret store, not source control:

| Variable | Required | Purpose |
|---|---:|---|
| `DB_HOST` | Yes | PostgreSQL server host |
| `DB_PORT` | No | PostgreSQL port; defaults to `5432` |
| `DB_NAME` | Yes | Application database |
| `DB_USERNAME` | Yes | Application database user |
| `DB_PASSWORD` | Yes | Application database password |
| `SMTP_HOST` | Yes | SMTP server |
| `SMTP_PORT` | No | SMTP port; defaults to `587` |
| `SMTP_USERNAME` | Yes | SMTP username |
| `SMTP_PASSWORD` | Yes | SMTP password |
| `NOTIFICATION_FROM` | Yes | Sender address for notifications |
| `OPENAI_API_KEY` | Yes | OpenAI provider credential |
| `DB_POOL_MAX_SIZE` | No | Hikari maximum connections; defaults to `10` |
| `DB_POOL_MIN_IDLE` | No | Hikari minimum idle connections; defaults to `2` |
| `DB_CONNECTION_TIMEOUT_MS` | No | Connection acquisition timeout; defaults to `30000` |

The shared/default profile retains local development defaults. For local HTTP development, set `SESSION_COOKIE_SECURE=false`; the production profile always enables secure/HttpOnly/Lax session cookies, disables SQL display and Open EntityManager in View, and disables error-detail responses.

The production Hikari pool also defaults to a 5-second validation timeout, 10-minute idle timeout, 30-minute maximum lifetime, and 5-minute keepalive; leak detection is disabled unless `DB_LEAK_DETECTION_THRESHOLD_MS` is set. Size the pool against PostgreSQL's connection budget across all application replicas and worker activity.

Serve production traffic over HTTPS. The `Secure` cookie flag is enabled in the production profile. HSTS remains conditional on Spring Security recognizing the request as secure; configure trusted forwarded-header handling or HSTS at the TLS-terminating edge as appropriate for the deployment. Do not trust arbitrary forwarded headers from untrusted clients.

## Cross-origin widget and dashboard

Cross-origin access is enabled only for `/public/v1/widgets/**`; those public endpoints do not use credentials. Dashboard and owner APIs have no permissive CORS configuration. Origins are currently unrestricted for the public embed API, which is intentionally anonymous; per-customer origin restrictions are not implemented. Do not use this API for authenticated or tenant-owner operations.

The widget is delivered as a script, not an iframe. The application sends a restrictive Content Security Policy with inline styles permitted because existing dashboard views contain inline styles; scripts, forms, and connections are limited to the application's own origin. Revisit this policy if external assets or scripts are introduced.

## Monitoring endpoints

`/actuator/health` and its liveness/readiness routes expose status only. Other exposed Actuator endpoints require `ROLE_MONITORING`; do not grant that role to ordinary dashboard users.

## Operations

- [Production deployment guide](./docs/PRODUCTION-DEPLOYMENT.md)
- [Deployment verification checklist](./docs/DEPLOYMENT-CHECKLIST.md)
- [Rollback guide](./docs/ROLLBACK-GUIDE.md)
- [PostgreSQL backup and recovery guide](./docs/POSTGRES-BACKUP-RECOVERY.md)
