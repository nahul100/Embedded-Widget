# Monitoring and observability

## Health probes

Actuator exposes only `health` and `metrics` over HTTP. Health responses hide
component details. The liveness group contains only Spring's liveness state and does
not check PostgreSQL or external providers. The readiness group includes application
readiness and the PostgreSQL `db` health indicator.

Use the following endpoints for infrastructure probes:

```text
GET /actuator/health/liveness
GET /actuator/health/readiness
```

`/actuator/health` is also available and returns only the overall status. AI, SMTP,
and webhook integrations are never contacted by a health indicator. Liveness remains
healthy during a database outage; readiness reports unavailable when its database
check fails.

The three health URLs are the only unauthenticated Actuator routes. Keep them behind
the application ingress/network boundary; they intentionally return status only.
Metrics and every other `/actuator/**` URL require the existing application
authentication. Sensitive endpoints such as `env`, `configprops`, `beans`, and heap
dumps are not exposed.

## Metrics

Micrometer records Spring MVC's aggregate `http.server.requests` metrics and the
platform's bounded business metrics:

- `platform.submissions` and `platform.submissions.duration`, tagged only with
  `outcome` (`accepted`, `replayed`, `rejected`, or `error`).
- `platform.notifications.delivery`,
  `platform.notifications.delivery.duration`,
  `platform.notifications.retries`, and
  `platform.notifications.worker`.
- `platform.ai.analysis`, `platform.ai.analysis.duration`, and
  `platform.ai.worker`.

The metrics endpoint is protected by the same authentication as other Actuator
endpoints:

```text
GET /actuator/metrics
GET /actuator/metrics/platform.submissions
GET /actuator/metrics/http.server.requests
```

No Prometheus registry or `/actuator/prometheus` endpoint is installed. To scrape
with Prometheus, add the Micrometer Prometheus registry and a monitoring-client
authentication mechanism before exposing that endpoint. Do not make it public; keep
it on a private management network and restrict credentials/ingress to authorized
scrapers. In the current configuration, use an authenticated monitoring session for
manual metrics inspection. The metric tags deliberately exclude tenant, user, widget,
submission, email, and arbitrary request values.

The metrics are process-wide operational aggregates; they do not represent a tenant's
financial usage, lead volume, or other tenant-specific business data.

## Logs and correlation

Development keeps Spring Boot's readable console format. Activate the `prod` profile
to enable Boot's Logstash-compatible structured JSON console formatter. Structured
records include MDC fields, including `correlationId`. Every request receives a
validated `X-Correlation-ID` or a generated UUID; the value is returned in the
response header and removed from MDC when request processing ends.

Do not add request-body logging or log credentials, tokens, session IDs, or customer
submission data. SQL logging is disabled by default and in the `prod` profile.
