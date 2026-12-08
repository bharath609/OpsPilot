# ADR 0005 — Production baseline before feature expansion

- **Status:** Accepted
- **Date:** 2026-12-04
- **Deciders:** OpsPilot engineering

## Context

The MVP demonstrated the ITSM domain end to end, but its verification and operations story was
thin: the HTTP suite only used H2, credentials had no lockout or throttling, refresh-token reuse
was not detected, there were no business metrics or probes, and CI did not exercise a browser or
the runtime container. The next increment had to improve confidence in the existing product
rather than add more ITSM features.

## Decision

Adopt a production-oriented baseline with these constraints:

- **PostgreSQL is a first-class test target.** The same HTTP test suite runs against H2 for fast
  local feedback and PostgreSQL 16 via Testcontainers; the PostgreSQL run also asserts Flyway
  migration history and demo seed rows. PostgreSQL-specific SQL typing bugs are fixed rather
  than papered over with H2-only behaviour.
- **Observability is built in.** Micrometer exports Prometheus metrics, Actuator exposes
  liveness/readiness probes, and business gauges track outbox backlog/age and SLA clock states.
  ECS JSON logging and OTLP tracing are opt-in profiles so local development remains readable.
- **Credential abuse has explicit controls.** Failed attempts are persisted and lock the account
  after a configurable threshold. Login and refresh are rate limited per client source. Reuse of
  a revoked refresh token revokes all remaining active tokens for that user. Rate limiting was
  initially per instance; ADR 0006 adds an optional Redis-backed store for multi-replica limits.
- **Browser paths are tested.** A Playwright smoke test logs in and traverses dashboard, ticket
  detail, audit, SLA, and knowledge pages against the packaged jar, failing on browser console
  errors.
- **Containers are verified, not just built.** CI builds the runtime image, scans it with Trivy,
  starts the PostgreSQL compose stack, and verifies login plus a report request.
- **Security headers are set at the application edge.** CSP, HSTS, frame denial, referrer policy,
  and permissions policy are emitted by Spring Security; CORS and an origin guard protect cookie
  endpoints.
- **Runtime dependencies are patched ahead of the BOM where safe.** Tomcat, Jackson, PostgreSQL
  JDBC, Snappy, LZ4, and BouncyCastle are pinned in the parent POM to versions that clear the
  container scan. The Alpine base is upgraded during the image build.

## Consequences

**Positive**

- PostgreSQL-only defects are caught before deployment.
- Operators get scrapeable metrics and standard Kubernetes-style probes.
- Credential stuffing and token replay are materially harder.
- The packaged artifact and compose stack are exercised on every change.
- Remaining production gaps are explicit rather than hidden.

**Negative / trade-offs**

- CI is slower because it runs two database suites, a browser, and a container stack.
- The in-memory fixed-window limiter is not globally consistent across replicas (addressed by
  ADR 0006's optional Redis store).
- Account lockout is a denial-of-service vector if an attacker targets known usernames; the rate
  limiter and generic error responses reduce, but do not eliminate, that risk.
- Metrics and tracing add dependencies and configuration surface.
- This baseline did not make the application production-certified. The Spring MVC advisories and
  the deployment gaps were addressed by [ADR 0006](0006-production-deployment-baseline.md);
  OIDC/MFA and capacity certification remain future work.

## Future work

- OIDC authorization-code + PKCE, MFA, and step-up authentication. Local TOTP MFA is implemented,
  including tenant-wide enforcement.
- Bot protection at the edge and gateway-level rate limiting.
- Capacity and failover certification against production-sized PostgreSQL.
- Cross-browser Playwright coverage and accessibility checks.

## Status update (2026-12)

Optional per-user TOTP MFA and tenant-wide enforcement are now implemented, with forced enrollment
and an audited administrator reset. The production baseline also gained a `prod` startup guard,
scheduled data retention, SLO recording/burn-rate rules, and digest-pinning/rollback scripts.
OIDC/SSO, bot protection, and capacity/failover certification remain future work.
