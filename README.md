# OpsPilot

OpsPilot is a tenant-aware enterprise IT service management (ITSM) application built as a
modular monolith with a React SPA. It covers the operational core of an IT service desk:
incidents and service requests, business-calendar SLA clocks, an auditable ticket lifecycle,
a service catalogue, assets, change management with a CAB approval record, a knowledge base,
notifications, and a hash-chained audit trail.

> **Status:** portfolio-grade reference implementation with a **production-oriented baseline**:
> the same HTTP suite runs against PostgreSQL via Testcontainers, the API exports Prometheus
> metrics and health probes, credentials have account lockout plus shared (Redis) or local rate
> limiting, optional TOTP MFA is available per user, refresh/logout require a double-submit CSRF
> token, refresh-token reuse revokes the family, Playwright smoke tests run in CI, and the runtime
> image is scanned with Trivy. Deployment manifests, a Prometheus/Grafana stack with SLO rules,
> retention cleanup, and k6 load-test scripts are included. It is **not production-certified**:
> OIDC/SSO, attachments, a Kafka consumer, and load-tested capacity planning remain out of scope.
> See [Known limitations](#known-limitations).

---

## Download

Download the latest release from
**[GitHub Releases](https://github.com/bharath609/OpsPilot/releases/latest)** — either the
recommended zip bundle or the standalone runnable jar — then:

```bash
java -jar opspilot.jar
```

Java 21 or newer is required. The jar embeds the React UI and starts with an embedded H2 database
and demo data at <http://localhost:8080>, so there is nothing else to install for a first run.
See [docs/download.md](docs/download.md) for checksum verification, configuration, upgrades, and
the PostgreSQL, Docker, and Kubernetes paths.

OpsPilot is released under the [MIT License](LICENSE).

---

## Contents

- [Download](#download)
- [What works today](#what-works-today)
- [Architecture](#architecture)
- [Tech stack](#tech-stack)
- [Quick start](#quick-start)
- [Demo accounts](#demo-accounts)
- [Configuration](#configuration)
- [API and OpenAPI](#api-and-openapi)
- [Tests](#tests)
- [Project layout](#project-layout)
- [Security posture](#security-posture)
- [Known limitations](#known-limitations)
- [Docker and PostgreSQL](#docker-and-postgresql)
- [Further documentation](#further-documentation)

---

## What works today

All of the following are implemented and exercised end to end (HTTP + UI):

**Tenancy and access**
- Strict tenant isolation. The tenant is taken from the signed JWT, never from request JSON;
  cross-tenant identifiers return `404` so existence is not leaked.
- Local authentication with Argon2id password hashes, short-lived JWT access tokens, and
  rotating refresh tokens in an `HttpOnly`, `SameSite=Strict` cookie.
- Persistent account lockout after repeated failures, rate limits shared through Redis (or local
  counters for a single node), double-submit CSRF protection on refresh/logout, and refresh-token
  reuse detection that revokes the user's active token family.
- Optional per-user TOTP two-factor authentication with a short-lived single-use challenge, a
  `/security` enrollment page, hashed one-time recovery codes, and an audited administrator reset.
- Tenant-wide MFA requirement: an administrator who already uses MFA can require every account to
  enroll at next sign-in. Users without an authenticator get a short-lived enrollment challenge
  instead of an access token.
- Role-based access control (`EMPLOYEE`, `AGENT`, `LEAD`, `APPROVER`, `ADMIN`) with
  fine-grained permissions and `403` on missing permission.
- User and team administration, team membership, and tenant profile view.

**Ticketing**
- Incidents and service requests with an impact × urgency priority matrix (P1–P4).
- Full lifecycle: `NEW → TRIAGED/ASSIGNED → IN_PROGRESS → PENDING_* → RESOLVED → CLOSED`,
  with enforced transitions and next-state hints.
- Assignment to a user and/or team; major-incident flag and raise-major-incident action.
- Requester and internal comments; employees only ever see their own tickets and public
  comments.
- Cursor-paginated search/filter by status, kind, priority, assignee, team, and free text.

**SLA governance**
- SLA policies per tenant, priority, and ticket kind, with response and resolution targets.
- Business calendars (timezone, working days, working hours) and business-time calculation.
- Live SLA clocks that report running/at-risk/breached/met states and remaining minutes.
- Clocks pause while a ticket is `PENDING_REQUESTER` or `PENDING_VENDOR` and resume on progress.
- Scheduled evaluation of at-risk/breached clocks, plus tenant dashboards and CSV export.

**Service catalogue and knowledge**
- Catalogue items with category, code, availability, and request-from-catalogue flow.
- Knowledge articles with draft/published/archived states, revisions, and publish permissions.

**Assets and change**
- Asset register and models with lifecycle states, ownership, location, and purchase date.
- Change requests with risk, schedule window, implementation/rollback plans, and CAB approvals.
- Only users holding `APPROVER` or `ADMIN` can be assigned as approvers; decisions are recorded.

**Cross-cutting**
- Hash-chained, append-only audit trail (SHA-256, previous-hash linkage) for business actions.
- Transactional outbox written in the same transaction as the business change; a relay drains
  pending events (Kafka publishing is optional and off by default).
- RFC 9457 `application/problem+json` errors with a stable `code` and `correlationId`.
- Optimistic locking with JPA `@Version` and HTTP `ETag` / `If-Match` on ticket mutations.
- Idempotency support for unsafe requests, correlation IDs, structured logs, and an optional
  JSON/ECS logging profile.
- Prometheus metrics (`/actuator/prometheus`), liveness/readiness probes, and optional OTLP
  tracing. Business gauges cover outbox backlog/age and SLA clock states. A provisioned
  Prometheus/Alertmanager/Grafana stack and alert rules live in `platform/observability`.
- CSP, HSTS, `X-Frame-Options: DENY`, `Referrer-Policy`, and `Permissions-Policy` headers.
- OpenAPI 3 via springdoc (`/v3/api-docs`, `/swagger-ui.html`).
- Responsive React SPA embedded in the Spring Boot jar for single-artifact deployment.
- Kubernetes manifests (Deployment, Service, Ingress, HPA, PDB, NetworkPolicy, ServiceMonitor) and
  k6 load-test scripts under `platform/`.

---

## Architecture

OpsPilot is a **modular monolith**: one deployable, nine business modules with explicit
published interfaces. Modules never reach into each other's repositories or entities; the
composition root (`apps/api`) wires HTTP, security, persistence, scheduling, and seeding.

```
apps/api                  Spring Boot composition root, controllers, security, seed
modules/common            errors, tenant/user context, pagination, outbox, clock
modules/organization      tenants, teams, membership
modules/identity          users, roles, permissions, auth, refresh tokens
modules/audit             hash-chained audit log and query API
modules/notification      per-user notification inbox
modules/sla               policies, calendars, clocks, evaluation
modules/ticketing         tickets, lifecycle, comments, catalogue, stats
modules/knowledge         articles, revisions, publishing
modules/assets            assets, models, change requests, CAB approvals
apps/web                  React 19 + TypeScript + Vite SPA
```

See [docs/architecture.md](docs/architecture.md) for the request flow, data model, eventing,
and SLA calculation. Decisions are recorded as ADRs in [docs/adr](docs/adr).

---

## Tech stack

| Area | Choice |
| --- | --- |
| Language / runtime | Java 21 (Temurin) |
| Framework | Spring Boot 4.2.0, Spring Framework 7, Spring Security 7, Spring Data JPA |
| Database / migrations | PostgreSQL 16 in production profile; H2 (PostgreSQL mode) locally; Flyway |
| Auth | Argon2id (`spring-security-crypto` + BouncyCastle), JJWT 0.13.0 |
| Rate limiting | Optional Redis (Lettuce) shared counters; in-memory fallback |
| API docs | springdoc-openapi 3.2.1 |
| Frontend | React 19, TypeScript, React Router 7, Vite 8 — hand-written CSS, no UI kit |
| Build | Maven multi-module; npm for the SPA |
| Tests | JUnit 5/6, Spring Boot Test, TestRestTemplate, Testcontainers (PostgreSQL, Redis), Playwright |
| Observability | Micrometer, Prometheus registry, Actuator probes, optional OpenTelemetry tracing |

---

## Quick start

### Prerequisites

- JDK 21 and Maven 3.9+ on `PATH`, **or** use the bundled Windows bootstrap:

  ```powershell
  .\scripts\bootstrap-toolchain.ps1   # downloads Temurin JDK 21 + Maven into .tools
  . .\scripts\env.ps1                 # sets JAVA_HOME/PATH for the current shell
  ```

- Node.js 22+ and npm for the SPA (only needed to rebuild the UI).

### Build everything (backend + embedded SPA)

Stop a running API before rebuilding; the jar is locked while it runs. `build-all.ps1` aborts
with the exact stop command if `logs/api.pid` points to a live process.

```powershell
# Windows PowerShell, from the repository root
.\scripts\build-all.ps1
java -jar apps\api\target\opspilot-api-0.1.0.jar
```

```bash
# macOS / Linux
cd apps/web && npm ci && npm run build && cd ../..
mkdir -p apps/api/src/main/resources/static
cp -r apps/web/dist/* apps/api/src/main/resources/static/
mvn -B -DskipTests package
java -jar apps/api/target/opspilot-api-0.1.0.jar
```

Open <http://localhost:8080>. On first start Flyway creates the schema and the demo seeder
inserts two tenants, users, teams, calendars, SLA policies, tickets, assets, changes, and
articles. The H2 file database lives under `./data/opspilot`.

### Backend-only build (API on :8080, no UI)

```powershell
. .\scripts\env.ps1
mvn -B -DskipTests package
java -jar apps\api\target\opspilot-api-0.1.0.jar
```

Swagger UI: <http://localhost:8080/swagger-ui.html> · OpenAPI JSON: `/v3/api-docs`

### Frontend development (Vite on :5173, proxy to :8080)

Start the API first, then:

```bash
cd apps/web
npm install
npm run dev
```

Vite proxies `/api` to `http://localhost:8080`. The backend allows the dev and embedded origins
via `OPSPILOT_ALLOWED_ORIGINS` (default `http://localhost:5173,http://localhost:8080`).

### Reset the local database

```powershell
Stop-Process -Id (Get-Content .\logs\api.pid) -Force -ErrorAction SilentlyContinue
Remove-Item -Recurse -Force .\data\opspilot
```

---

## Demo accounts

All demo users share the password **`Passw0rd!`**. Tenants are selected by slug at login.

| Tenant | Slug | Email | Roles | Useful for |
| --- | --- | --- | --- | --- |
| Acme Corporation | `acme` | `admin@acme.test` | ADMIN | Everything, admin screens |
| Acme Corporation | `acme` | `lead@acme.test` | LEAD | Assignment, CAB, audit, SLA management |
| Acme Corporation | `acme` | `agent@acme.test` | AGENT | Working tickets, assets, changes |
| Acme Corporation | `acme` | `agent2@acme.test` | AGENT | Second agent for assignment tests |
| Acme Corporation | `acme` | `employee@acme.test` | EMPLOYEE | Employee-scoped view |
| Acme Corporation | `acme` | `employee2@acme.test` | EMPLOYEE | Isolation between employees |
| Acme Corporation | `acme` | `approver@acme.test` | APPROVER | CAB decisions only |
| Globex Industries | `globex` | `admin@globex.test` | ADMIN | Second-tenant isolation |
| Globex Industries | `globex` | `employee@globex.test` | EMPLOYEE | Cross-tenant 404 checks |

The login page also exposes one-click chips for these accounts.

To publish this deployment from a phone or another network without paying for hosting, see
[Public demo on a local workstation](docs/public-demo.md). It uses a free Tailscale Funnel for a
stable `https://….ts.net` URL, with a disposable Cloudflare quick tunnel as a fallback. Both are
demo paths, not production.

---

## Configuration

Environment variables override `application.yml`:

| Variable | Default | Purpose |
| --- | --- | --- |
| `OPSPILOT_DB_URL` | H2 file URL | JDBC URL |
| `OPSPILOT_DB_USER` / `OPSPILOT_DB_PASSWORD` | `sa` / empty | Database credentials |
| `OPSPILOT_DB_DRIVER` | `org.h2.Driver` | JDBC driver class |
| `OPSPILOT_DB_POOL_SIZE` | `10` | Hikari maximum pool size per replica |
| `OPSPILOT_DB_MIN_IDLE` | `2` | Hikari minimum idle connections per replica |
| `OPSPILOT_DB_CONNECTION_TIMEOUT_MS` | `5000` | Time to wait for a pooled connection |
| `OPSPILOT_DB_MAX_LIFETIME_MS` | `1800000` | Maximum pooled-connection lifetime (30 minutes) |
| `SPRING_PROFILES_ACTIVE` | *(none)* | Set to `postgres,json,prod` in production |
| `OPSPILOT_JWT_SECRET` | local dev key | HMAC signing key — **must** be replaced outside local dev |
| `OPSPILOT_COOKIE_SECURE` | `false` | Set `true` behind HTTPS |
| `OPSPILOT_ALLOWED_ORIGINS` | `http://localhost:5173,http://localhost:8080` | Comma-separated CORS and cookie-origin allowlist |
| `OPSPILOT_TRUST_FORWARDED_HEADERS` | `false` | Trust `X-Forwarded-For` only behind a known proxy |
| `OPSPILOT_SEED` | `true` | Run the idempotent demo seeder |
| `OPSPILOT_KAFKA_ENABLED` | `false` | Publish outbox events to Kafka when enabled |
| `OPSPILOT_ACCESS_TTL` | `PT15M` | Access-token lifetime |
| `OPSPILOT_JWT_ISSUER` | `opspilot` | JWT issuer claim included in every access token |
| `OPSPILOT_AUTH_MAX_FAILED` | `5` | Failed logins before the account is temporarily locked |
| `OPSPILOT_AUTH_LOCK_DURATION` | `PT15M` | Temporary lock duration |
| `OPSPILOT_LOGIN_RATE_LIMIT` | `10` | Login requests per minute per client source |
| `OPSPILOT_REFRESH_RATE_LIMIT` | `30` | Refresh requests per minute per client source |
| `OPSPILOT_MFA_RATE_LIMIT` | `10` | MFA verification requests per minute per client source |
| `OPSPILOT_OIDC_RATE_LIMIT` | `20` | OIDC start and exchange requests per minute per client source |
| `OPSPILOT_OIDC_ENABLED` | `false` | Enable OpenID Connect federation |
| `OPSPILOT_OIDC_ISSUER` | empty | Provider issuer URL, for example `https://idp.example.com/realms/opspilot` |
| `OPSPILOT_OIDC_CLIENT_ID` / `OPSPILOT_OIDC_CLIENT_SECRET` | empty | Confidential client registered with the provider |
| `OPSPILOT_OIDC_REDIRECT_URI` | `http://localhost:8080/api/v1/auth/oidc/callback` | Exact callback registered with the provider |
| `OPSPILOT_OIDC_PROVIDER_NAME` | `Single sign-on` | Label shown on the sign-in page |
| `OPSPILOT_OIDC_TENANT_CLAIM` | `tenant` | ID-token claim that carries the tenant slug |
| `OPSPILOT_OIDC_REQUIRE_VERIFIED_EMAIL` | `true` | Reject ID tokens with an unverified email |
| `OPSPILOT_OIDC_STATE_TTL` / `OPSPILOT_OIDC_EXCHANGE_TTL` | `PT5M` / `PT2M` | Authorization-request and exchange-code lifetimes |
| `OPSPILOT_OIDC_POST_LOGIN_REDIRECT` / `OPSPILOT_OIDC_POST_LINK_REDIRECT` | `/login` / `/security` | SPA landing paths after sign-in and after account linking |
| `OPSPILOT_OIDC_METADATA_CACHE` / `OPSPILOT_OIDC_CLOCK_SKEW` | `PT10M` / `PT60S` | Discovery/JWKS cache and token clock leeway |
| `OPSPILOT_MFA_ISSUER` | `OpsPilot` | Label shown by authenticator apps |
| `OPSPILOT_MFA_CHALLENGE_TTL` | `PT5M` | Lifetime of a pending MFA login challenge |
| `OPSPILOT_MFA_RECOVERY_CODES` | `10` | Recovery codes issued per enrollment (1–20) |
| `OPSPILOT_OPENAPI_ENABLED` | `true` locally / `false` in prod | Serve `/v3/api-docs` |
| `OPSPILOT_SWAGGER_UI_ENABLED` | `true` locally / `false` in prod | Serve the Swagger UI |
| `OPSPILOT_RATE_LIMIT_STORE` | `memory` | `memory` (single node) or `redis` (shared counters) |
| `OPSPILOT_REDIS_HOST` / `OPSPILOT_REDIS_PORT` | `localhost` / `6379` | Redis connection for shared rate limiting |
| `OPSPILOT_REDIS_PASSWORD` | empty | Redis password |
| `OPSPILOT_REDIS_HEALTH` | `false` | Include Redis in the actuator health aggregate |

The `prod` profile (`SPRING_PROFILES_ACTIVE=postgres,json,prod`) switches to secure cookies, disables
the demo seed, and refuses to start if the JWT secret is a development default, the cookie is not
secure, the allowed origins include localhost, or the datasource is H2. See
`application-prod.yml` and `ProductionConfigGuard`.

SLA evaluation and outbox relay intervals are configurable under `opspilot.sla` and
`opspilot.outbox` in `application.yml`.

The `json` profile emits ECS-structured console logs. The `tracing` profile exports OTLP traces
to `${OTEL_EXPORTER_OTLP_ENDPOINT}`; both are opt-in so local runs stay quiet. In containers,
`SPRING_PROFILES_ACTIVE=postgres,json` is the default.

When `OPSPILOT_RATE_LIMIT_STORE=redis`, the limiter degrades to local counters if Redis becomes
unreachable and increments `opspilot_auth_rate_limit_redis_failures_total`.

### Single sign-on (OIDC)

OpsPilot supports the OpenID Connect authorization-code flow with PKCE (`S256`). It remains the
issuer of its own access and refresh tokens; the provider only proves who the human is. The browser
is redirected with `state` and `nonce`, the API verifies the ID token signature, issuer, audience,
nonce, validity window, and the tenant claim, and then redirects to the SPA with a single-use code.
The SPA exchanges that code for an OpsPilot session, so no token or provider code sits in a URL.

Per-tenant modes, set under **Administration → Tenant**:

| Mode | Behaviour |
| --- | --- |
| `DISABLED` | No federated sign-in is offered (default). |
| `LINK_ONLY` | Only identities already linked to a tenant user may sign in. |
| `AUTO_PROVISION` | An unknown identity is created with the tenant default role. |

Identity is the `(issuer, subject)` pair. Email is descriptive metadata and never links or merges
accounts by itself. `AUTO_PROVISION` creates a new account for an unseen identity; if a local account
already uses the asserted email, the sign-in is rejected with `link_required` instead of being
merged into it.

An existing account is linked deliberately: enable `LINK_ONLY` or `AUTO_PROVISION` for the tenant,
sign in with the password, open **Security**, and use **Link with single sign-on**. The API records
the `(issuer, subject)` pair against the signed-in user, so control of the local account is proven
first. The same card can unlink the identity later; unlinking is audited and is refused when it would
leave a password-less tenant without another administrator who has completed a federated sign-in.
Password login stays available until an administrator disables it; that is only allowed after an
administrator has completed a federated sign-in, so a provider outage cannot lock everyone out.

Local test provider (development only):

```powershell
docker compose -f platform/keycloak/compose.yaml up -d
$env:OPSPILOT_OIDC_ENABLED = "true"
$env:OPSPILOT_OIDC_ISSUER = "http://localhost:8081/realms/opspilot"
$env:OPSPILOT_OIDC_CLIENT_ID = "opspilot-api"
$env:OPSPILOT_OIDC_CLIENT_SECRET = "dev-only-opspilot-oidc-secret"
java -jar opspilot.jar
```

Then, in another shell, run the recorded walkthrough:

```powershell
python scripts/oidc-walkthrough.py --mode LINK_ONLY
```

It signs in with the demo password, links the account through Keycloak, switches the tenant to
`LINK_ONLY`, signs in through the provider, exchanges the single-use code, verifies `/auth/me` and
the audit trail, unlinks the identity, confirms the provider sign-in is rejected with
`link_required`, and links it again. See `platform/keycloak/README.md` for the full fixture and
`docs/oidc-provider-checklist.md` for Entra ID, Okta, and Google Workspace guidance (that guidance
is not a completed production integration).

---

## API and OpenAPI

Base path: `/api/v1`. Authentication uses `Authorization: Bearer <accessToken>`; the refresh
token is the `opspilot_rt` cookie scoped to `/api/v1/auth`.

Representative endpoints:

| Area | Endpoints |
| --- | --- |
| Auth | `POST /auth/login`, `POST /auth/refresh`, `POST /auth/logout`, `GET /auth/me` |
| Tickets | `GET/POST /tickets`, `POST /incidents`, `POST /service-requests`, `GET /tickets/{id}`, `POST /tickets/{id}/assignments`, `/comments`, `/transitions`, `/resolve`, `/incidents/{id}/major-incident` |
| Catalogue | `GET/POST /request-catalog` |
| SLA | `GET/POST /sla-policies`, `PUT /sla-policies/{id}`, `GET /sla-calendars`, `GET /sla/clocks`, `GET /sla/stats` |
| Reports | `GET /reports/dashboard`, `GET /reports/sla`, `GET /reports/sla/export` |
| Assets | `GET/POST /assets`, `PATCH /assets/{id}`, `GET/POST /asset-models` |
| Changes | `GET/POST /changes`, `POST /changes/{id}/submit`, `/approvals`, `/implement` |
| Knowledge | `GET/POST /knowledge/articles`, `PUT /knowledge/articles/{id}`, `/publish`, `/archive`, `/revisions` |
| Audit | `GET /audit-events` |
| Notifications | `GET /notifications`, `GET /notifications/unread-count`, `POST /notifications/{id}/read` |
| Admin | `GET/POST /users`, `GET/POST /teams`, `GET/POST /teams/{id}/members`, `GET /tenant` |

Ticket mutations support optimistic concurrency:

```http
POST /api/v1/tickets/{id}/transitions
If-Match: "3"
Content-Type: application/json

{ "status": "IN_PROGRESS", "note": "Started investigation" }
```

A stale `If-Match` returns `409 Conflict` as `application/problem+json` with
`"code": "conflict"`.

---

## Tests

```powershell
. .\scripts\env.ps1
mvn -B test
```

The suite currently contains **55 tests**: H2 16, PostgreSQL 17, auth rate-limit 2,
Redis limiter 1, scheduler lease 2, business-calendar 9, ticketing rules 3, TOTP 3, production
config guard 2. The PostgreSQL and Redis suites require a running Docker-compatible engine;
Testcontainers automatically skips them when Docker is unavailable.

- `BusinessCalendarCalculatorTest` — working-hour arithmetic, weekends, and time-zone edges.
- `TicketingRulesTest` — impact × urgency priority derivation and lifecycle transition rules.
- `TotpServiceTest` — RFC 6238 SHA-1 vector, one-step skew, and malformed-code rejection.
- `ProductionConfigGuardTest` — rejects development secrets, insecure cookies, seed data, localhost
  origins, and H2; accepts a safe PostgreSQL/HTTPS configuration.
- `H2ApiIntegrationTest` — full HTTP scenarios on a random port with an isolated in-memory H2
  database: login/me, invalid-credential problem details, lockout, refresh rotation/reuse,
  MFA enroll → challenge → verify → disable, tenant-wide MFA enforcement with forced enrollment,
  P1 creation with SLA clock, assign → transition → resolve with `ETag`/`If-Match` and a stale-tag
  `409`, cross-tenant `404`s, employee ticket scoping, catalogue authorization, security headers,
  and Prometheus metrics.
- `PostgresApiIntegrationTest` — the same HTTP suite plus Flyway and seed verification against a
  real PostgreSQL 16 container.
- `LoginRateLimitFilterTest` — fixed-window limits, RFC 9457 `429` responses, and non-auth
  traffic passthrough.
- `RedisRateLimitStoreTest` — two store instances observe one shared Redis counter and the
  window TTL is applied.
- `SchedulerLeaseIntegrationTest` — one replica holds the outbox/SLA lease, a second replica is
  blocked, and an expired lease can be taken over.

Browser smoke tests (Playwright, Chromium) run against a packaged jar:

```powershell
# with the API running on http://localhost:8080
cd apps\web
npm run test:e2e
```

CI runs the Maven suite against H2, PostgreSQL, and Redis, executes the Playwright smoke test
against the packaged jar, builds and scans the runtime image, then starts the PostgreSQL compose
stack and verifies login plus a report request end to end.

---

## Project layout

```
pom.xml                        Maven reactor (11 modules)
scripts/
  env.ps1                      Loads bundled JDK/Maven into the shell
  bootstrap-toolchain.ps1      Downloads Temurin JDK 21 + Maven 3.9 into .tools
  build-all.ps1                Build web → embed → package API jar
apps/
  api/                         Spring Boot application + Flyway + seed
  web/                         React SPA (Vite) + Playwright smoke tests
modules/
  common/ organization/ identity/ audit/ notification/ sla/ ticketing/ knowledge/ assets/
docs/
  architecture.md
  alerting.md                   Severity, ownership, escalation, and runbook links
  download.md                   Public download and first-run guide
  production-readiness.md       Production workstreams, milestones, evidence
  project-report.md              Project report (Markdown; HTML/PDF alongside)
  secrets.md                    Secret sources, rotation, SOPS/age path
  adr/                         Architecture decision records
  security/threat-model.md
  runbook.md
platform/docker/               Dockerfile + compose (API + PostgreSQL 16, optional TLS edge)
platform/keycloak/             Local OIDC provider for SSO development
platform/observability/        Prometheus, Alertmanager, alert + SLO rules, Grafana dashboard
platform/k8s/                  Deployment, Redis, ingress, autoscaling, network policy
platform/loadtest/             k6 authenticated read-path load test
.github/workflows/ci.yml       Test, browser smoke, container scan, compose verification
```

---

## Security posture

Implemented:

- Argon2id password hashing; passwords and refresh tokens are never stored in plaintext.
- Refresh tokens are random 256-bit values, stored only as SHA-256 hashes, rotated on every
  refresh, revoked on logout, and delivered in an `HttpOnly`/`SameSite=Strict` cookie. Reusing a
  revoked token revokes the user's remaining active tokens. Refresh and logout also require a
  double-submit CSRF token (`opspilot_csrf` cookie plus `X-CSRF-Token` header).
- Failed logins are persisted; five failures lock the account for 15 minutes by default.
  Login, refresh, and MFA verification are rate limited per client source (shared through Redis
  when configured), and cross-site cookie requests are rejected by CORS, an origin guard, and CSRF.
- Optional TOTP MFA uses a five-minute single-use challenge capped at five attempts. Pending
  secrets only become active after a valid code, and recovery codes are SHA-256 hashes spent on
  first use. Disabling MFA requires the password and a valid factor, and revokes active sessions.
  A tenant administrator can require MFA for everyone once their own factor is active; users
  without one enroll at next sign-in.
- JWT access tokens are short lived (15 minutes by default) and carry tenant and role claims.
- A `prod` profile fails fast on development secrets, insecure cookies, H2, localhost origins, or
  an enabled demo seed. Refresh tokens, idempotency rows, MFA challenges, and published outbox
  events are removed by a scheduled, lease-guarded retention job.
- Tenant scoping is enforced in repositories and service boundaries; context is cleared in a
  `finally` block to avoid thread-pool leakage.
- Permission checks at the controller/service boundary; front-end visibility is cosmetic only.
- Audit entries are chained; a modified or deleted row breaks hash continuity.
- RFC 9457 errors avoid stack traces. Actuator exposes health probes, info, and Prometheus
  metrics only; CSP, HSTS, frame denial, referrer, and permissions headers are set by the API.

See [docs/security/threat-model.md](docs/security/threat-model.md) for assets, trust boundaries,
and residual risks.

---

## Known limitations

These are deliberate scope boundaries, not hidden failures:

- **No OIDC/SSO.** Local credentials only, with optional per-user TOTP and tenant-wide enforcement.
  Enterprise SSO, account linking, and step-up authentication are documented targets. The audited
  admin reset is the supported recovery path when a user loses both authenticator and codes.
- **No attachments or email ingestion.** Ticket comments are text only.
- **Outbox relay is in-process.** Events are persisted transactionally and drained by a
  scheduled relay; a real Kafka consumer and dead-letter handling are not included. Delivery is
  at-least-once, so consumers must be idempotent.
- **Observability stack is included but not SLO-tuned.** Prometheus, Alertmanager, alert and SLO
  burn-rate rules, and a Grafana dashboard are in `platform/observability`; the 99.9%/p95 targets
  are provisional. Receiver routing, retention, log aggregation, and final SLO targets are
  deployment decisions. Rate limiting is shared through Redis when
  `OPSPILOT_RATE_LIMIT_STORE=redis`; the in-memory fallback is per instance.
- **Schedulers coordinate through a database lease.** The outbox relay and SLA evaluator acquire
  a TTL lease (`scheduler_lease`) so replicas do not run them concurrently. The lease expires if
  a replica crashes, and delivery remains at-least-once across failover.
- **H2 file database locally.** PostgreSQL 16 is exercised by Testcontainers and compose, and a
  k6 script is included, but capacity and failover have not been load-tested here.
- **No full-text search engine.** Ticket search is a bounded database query.
- **Browser coverage is a smoke suite.** Playwright covers the primary login/dashboard/ticket/
  audit flow; it is not a cross-browser regression suite.
- **No signature-based WAF or bot protection.** The optional compose `edge` profile adds a TLS proxy
  with per-IP quotas and size limits; add a WAF/gateway in front for internet-facing deployment.
- **Demo data is enabled by default locally.** Set `OPSPILOT_SEED=false` outside demos.

---

## Docker and PostgreSQL

```bash
docker compose -f platform/docker/compose.yaml up --build
```

This starts PostgreSQL 16 and the API on <http://localhost:8080> with the `postgres,json`
profiles, Flyway migrations, ECS JSON logs, and the demo seed. CI also builds the image, scans it
with Trivy, then verifies login and a dashboard report against the compose stack. Override
`OPSPILOT_JWT_SECRET` and `OPSPILOT_COOKIE_SECURE` before using it anywhere real.

The optional `edge` profile adds an nginx TLS proxy with per-IP quotas, body/header limits, and HSTS
on <https://localhost:8443> (plain HTTP on :8088 redirects). It needs a local certificate first:

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File .\scripts\edge-cert.ps1
docker compose -f platform/docker/compose.yaml --profile edge up -d --build
python scripts\edge-drill.py
```

The certificate is self-signed. The API container's port is bound to `127.0.0.1:8080`; the proxy is
the intended entry point. `OPSPILOT_TRUST_FORWARDED_HEADERS=true` is set only in this compose
deployment so audit and rate limiting see the real client address.

For a Kubernetes rollout, see [platform/k8s/README.md](platform/k8s/README.md). For metrics and
alerts, see [platform/observability/README.md](platform/observability/README.md); for load
testing, see [platform/loadtest/README.md](platform/loadtest/README.md).

Before a production cutover, run `scripts/production-preflight.ps1` in the deployment environment.
The Kubernetes bundle includes a production ConfigMap, hardened pod/network policy, HPA/PDB,
ServiceMonitor, an External Secrets template, and a daily PostgreSQL backup CronJob with restore
guidance. These artifacts still need your registry, database, Redis, DNS/TLS, secret manager, alert
receiver, and staging test environment.

---

## Further documentation

- [Download and run](docs/download.md)
- [Production readiness plan](docs/production-readiness.md)
- [Local Keycloak for SSO development](platform/keycloak/README.md)
- [Project report](docs/project-report.md) · [HTML](docs/project-report.html) · [PDF](docs/project-report.pdf)
- [Architecture and request flow](docs/architecture.md)
- [API guide](docs/api.md)
- [Threat model](docs/security/threat-model.md)
- [Runbook](docs/runbook.md)
- [Alerting and on-call](docs/alerting.md)
- [Secret handling](docs/secrets.md)
- [Public demo on a local workstation](docs/public-demo.md)
- ADRs: [modular monolith](docs/adr/0001-modular-monolith.md) ·
  [tenant isolation](docs/adr/0002-shared-schema-tenant-isolation.md) ·
  [transactional outbox](docs/adr/0003-transactional-outbox.md) ·
  [token strategy](docs/adr/0004-access-and-refresh-tokens.md) ·
  [production baseline](docs/adr/0005-production-baseline.md) ·
  [deployment baseline](docs/adr/0006-production-deployment-baseline.md) ·
  [scheduler lease](docs/adr/0007-scheduler-lease.md) ·
  [OIDC federation](docs/adr/0008-oidc-identity-federation.md)
