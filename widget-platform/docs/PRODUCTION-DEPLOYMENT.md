# Production deployment guide

This guide is provider-neutral. Deploy only the packaged application with external configuration and secrets supplied by the deployment platform's secret mechanism. Do not commit credentials or use `.env.example` as a secret store.

## Production environment variables

`SPRING_PROFILES_ACTIVE=prod` selects `application-prod.properties`. `ProductionEnvironmentInitializer` fails before application startup if any required secret/configuration value is missing or blank; its error names missing variable names only and does not print values.

| Variable | Required | Default / format | Purpose |
|---|---:|---|---|
| `SPRING_PROFILES_ACTIVE` | Yes | `prod` | Activates production settings. |
| `DB_HOST` | Yes | PostgreSQL DNS name/IP | Database host. |
| `DB_PORT` | No | `5432`; integer 1-65535 | PostgreSQL port. |
| `DB_NAME` | Yes | Database identifier | Application database. |
| `DB_USERNAME` | Yes | Database role | Runtime and Flyway role. |
| `DB_PASSWORD` | Yes | Secret | Database role password. |
| `SMTP_HOST` | Yes | SMTP host | Notification email provider. |
| `SMTP_PORT` | No | `587`; integer | SMTP port. |
| `SMTP_USERNAME` | Yes | Provider account | SMTP authentication. |
| `SMTP_PASSWORD` | Yes | Secret | SMTP credential. |
| `NOTIFICATION_FROM` | Yes | Sender email address | Email sender. |
| `OPENAI_API_KEY` | Yes | Secret | AI provider credential. |
| `OPENAI_MODEL` | No | `gpt-4o-mini` | AI model; configure pricing for the selected model. |
| `OPENAI_ENCODING` | No | Empty unless model mapping requires it | Tokenizer encoding override. |
| `OPENAI_INPUT_USD_PER_MILLION` | No | `0`; non-negative decimal | Input token pricing. |
| `OPENAI_OUTPUT_USD_PER_MILLION` | No | `0`; non-negative decimal | Output token pricing. |
| `NOTIFICATION_WEBHOOK_ALLOWED_HOSTS` | No | Empty | Comma-separated webhook host allowlist; configure only hosts intended for server-side delivery. |
| `DB_POOL_MAX_SIZE` | No | `10` | Hikari maximum connections per app instance. |
| `DB_POOL_MIN_IDLE` | No | `2` | Hikari minimum idle connections per instance. |
| `DB_CONNECTION_TIMEOUT_MS` | No | `30000` | Hikari acquisition timeout. |
| `DB_VALIDATION_TIMEOUT_MS` | No | `5000` | Hikari validation timeout. |
| `DB_IDLE_TIMEOUT_MS` | No | `600000` | Hikari idle connection timeout. |
| `DB_MAX_LIFETIME_MS` | No | `1800000` | Hikari connection lifetime. |
| `DB_KEEPALIVE_TIME_MS` | No | `300000` | Hikari keepalive interval. |
| `DB_LEAK_DETECTION_THRESHOLD_MS` | No | `0` (disabled) | Enable only for time-bounded diagnostics. |
| `SERVER_FORWARD_HEADERS_STRATEGY` | No | `NONE` | Set to `FRAMEWORK` only behind a trusted proxy that strips and rewrites client-supplied forwarding headers. |
| `NOTIFICATION_WORKER_ENABLED` | No | `true` | Scheduled outbox worker; disable only for isolated recovery verification. |
| `AI_WORKER_ENABLED` | No | `true` | Scheduled AI worker; disable only for isolated recovery verification. |

The safe placeholders-only [`.env.example`](../.env.example) lists the supported settings. Do not load it as-is; inject actual secrets through the platform's secret manager. The `.env` ignore rule is defense-in-depth, not permission to store production secrets in a local file.

## Database and startup

- `spring.jpa.hibernate.ddl-auto=validate`; Hibernate does not create or update the production schema.
- Flyway is enabled and runs on application startup. Review every pending migration before rollout. Back up the database before a migration that changes persistent data or is not trivially reversible.
- `spring.jpa.open-in-view=false`; controllers/services must fetch required data within transaction boundaries.
- Hikari defaults are per application instance. Size `maximumPoolSize × maximum replicas` together with Flyway connections, monitoring, administrative access, and other consumers; do not treat the default pool as a global limit.
- `server.shutdown=graceful` allows in-flight requests to finish, with a 30-second lifecycle shutdown phase. Configure the platform's termination grace period to exceed this value.
- Production errors omit exception, message, binding details, and stack traces. Structured console logs are enabled. Do not add request-body, authorization-header, credential, or lead-payload logging.

## HTTPS and reverse proxies

Production session cookies are `Secure`, `HttpOnly`, and `SameSite=Lax`; serve the application over HTTPS. The default `SERVER_FORWARD_HEADERS_STRATEGY=NONE` deliberately does not trust proxy headers.

If TLS terminates at a reverse proxy, set `SERVER_FORWARD_HEADERS_STRATEGY=FRAMEWORK` only when that proxy is a trusted boundary, removes client-provided `Forwarded` and `X-Forwarded-*` values, and inserts canonical values itself. Restrict direct access to the application port to that proxy. Otherwise, leave the strategy at `NONE` and configure HTTPS redirects/HSTS at the edge. Never enable forwarded-header processing just because a deployment has a proxy; arbitrary client-supplied values can influence scheme/host handling.

## Security, monitoring, and health

- CSRF remains enabled for browser/session operations; only the public widget submission path is excluded. Public widget CORS is credential-free; authenticated dashboard/owner APIs have no permissive CORS configuration.
- Actuator exposes health and metrics only. Health/liveness/readiness responses omit details; metrics and other Actuator routes require `ROLE_MONITORING`. Do not grant the monitoring role to ordinary dashboard users.
- Liveness excludes PostgreSQL so a database outage does not cause process restart loops. Readiness includes PostgreSQL and should remove an unready instance from service.
- The application has no per-customer public widget origin allowlist. Public widget endpoints are intentionally cross-origin and anonymous; do not use them for authenticated operations.

## Release and rollback

Use the [deployment verification checklist](./DEPLOYMENT-CHECKLIST.md) for each release and the [rollback guide](./ROLLBACK-GUIDE.md) for failure response. Application rollback is not equivalent to database rollback: Flyway migrations are not automatically reversed. Prefer forward-compatible expand/contract migrations and a tested backup restore when data/schema rollback is unavoidable.
