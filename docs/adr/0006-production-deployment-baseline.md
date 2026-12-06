# ADR 0006 — Production deployment baseline

- **Status:** Accepted
- **Date:** 2026-12-05
- **Deciders:** OpsPilot engineering

## Context

ADR 0005 raised verification and operational confidence, but four blockers remained before a
real deployment:

1. Spring Framework 6.2.19 carried two critical advisories whose only published fixes were in
   Spring Framework 7 / Spring Boot 4.
2. The refresh/logout endpoints relied on `SameSite=Strict`, CORS, and an origin check, with no
   explicit CSRF token.
3. Authentication rate limiting was per instance, so replicas could each grant the full budget.
4. Metrics existed, but there were no alert rules, dashboards, deployment manifests, or repeatable
   load-test scripts.

## Decision

Adopt a deployment baseline with these changes:

- **Move to Spring Boot 4.2.0 / Spring Framework 7.1 / Spring Security 7 / Jackson 3.** Migrate
  Jackson imports to `tools.jackson`, replace removed Boot test helpers with
  `spring-boot-resttestclient`, and update Testcontainers to 2.x coordinates. JJWT remains on
  Jackson 2; the transitive Jackson 2 BOM is pinned to the patched 2.21.9 line.
- **Add double-submit CSRF protection.** Login, refresh, and a bootstrap endpoint issue a random
  `opspilot_csrf` cookie (readable by the SPA, `SameSite=Strict`, `Secure` when configured).
  Refresh and logout require the matching `X-CSRF-Token` header and rotate the token on success.
  The HttpOnly refresh cookie remains the credential, so cross-site code cannot read the token and
  replay the cookie.
- **Make rate limiting shareable.** `OPSPILOT_RATE_LIMIT_STORE=redis` uses atomic Redis counters
  with a per-window TTL; the default remains in-memory for local runs. If Redis is unreachable the
  limiter falls back to local counters, increments a failure metric, and logs a warning.
- **Ship operations assets.** `platform/observability` contains Prometheus scrape config, alert
  rules, and a provisioned Grafana dashboard. `platform/k8s` contains Deployment, Service,
  Ingress, HPA, PDB, NetworkPolicy, optional Redis, and a ServiceMonitor. `platform/loadtest`
  contains a k6 authenticated read-path test.
- **Keep CI authoritative.** CI runs the full Maven suite (H2, PostgreSQL, Redis), the Playwright
  smoke test, the container build and Trivy scan, and the PostgreSQL compose smoke.

## Consequences

**Positive**

- The Spring MVC advisories are resolved by moving to a supported framework line.
- Cookie-authenticated endpoints have defence in depth beyond origin checks.
- Multiple replicas can enforce one authentication budget.
- Operators get dashboards, alerts, rollout manifests, and a load-test starting point.

**Negative / follow-up**

- Jackson 3 changes package names and exception semantics; code that serialises JSON must use
  `tools.jackson`. JJWT keeps Jackson 2 on the classpath, so two Jackson generations coexist until
  JJWT moves.
- Redis becomes another dependency when shared limiting is enabled. The fallback preserves
  availability but weakens the limit during a Redis outage.
- The outbox relay and SLA evaluator are lease-coordinated ([ADR 0007](0007-scheduler-lease.md));
  delivery remains at-least-once, so consumers must be idempotent.
- Capacity is not certified. The k6 script is a starting point; production sizing requires a
  staging run with production-like data and PostgreSQL.
