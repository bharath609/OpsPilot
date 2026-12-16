# OpsPilot — Project Report

**A tenant-aware enterprise IT service management platform built as a modular monolith**

Status as of **16 December 2026** · commit `cc84a0c` · local Kubernetes deployment, public demo, OIDC federation validated against a local Keycloak realm with email-domain mapping, self-service unlink, break-glass recovery and step-up confirmation, a TLS edge proxy with per-IP quotas and size limits, a tested PostgreSQL point-in-time restore drill, and alert runbooks with a rehearsed delivery path

---

## Executive summary

OpsPilot is a self-hostable IT service management (ITSM) platform for organisations that need a
single system of record for incidents, service requests, approvals, SLAs, assets, changes, and
knowledge. It is built as a **modular monolith**: one deployable Spring Boot artifact with nine
business modules, a React single-page application embedded in the same jar, and explicit published
interfaces between modules.

The project is unusual less because it has tickets and dashboards — many tools do — and more because
of the engineering discipline around those features:

- **Tenant isolation is an architectural invariant**, not a UI filter. The tenant is taken from the
  verified JWT, never from request JSON; cross-tenant identifiers return `404`.
- **Security is implemented in depth**: Argon2id passwords, short-lived JWTs, rotating refresh
  tokens with reuse detection, CSRF protection, persistent lockout, Redis-shared rate limits,
  optional TOTP MFA, tenant-wide MFA enforcement, an audited administrator reset, optional OIDC SSO
  with explicit account linking, step-up confirmation for sensitive changes, and a TLS edge proxy
  with per-IP quotas and request-size limits.
- **Correctness under concurrency and failure is designed in**: optimistic locking, idempotency
  keys, a transactional outbox, and a database lease that prevents duplicate schedulers.
- **The audit trail is tamper-evident**: append-only events linked by SHA-256 hashes.
- **The deployment is production-shaped**: hardened Kubernetes manifests, probes, HPA, PDB,
  NetworkPolicy, ServiceMonitor, backup CronJob, preflight checks, digest pinning, rollback
  procedures, Prometheus/Grafana/Alertmanager assets, and CI that runs real PostgreSQL and Redis
  tests.
- **Recovery and operations are rehearsed, not assumed**: WAL archiving plus `pg_basebackup`
  restored a deleted row to a target timestamp locally; 13 alerts carry severity and runbook links,
  and a synthetic alert plus its resolution reached a webhook receiver in about one second.
- **It runs for $0**: a single jar locally, or two API replicas on Docker Desktop Kubernetes, with
  a free Tailscale Funnel for a stable public demo URL.

The current public deployment is a **demo**, not a production service. There is no cloud
infrastructure, WAF, managed PostgreSQL with point-in-time recovery (only a local drill), managed
Redis HA, production OIDC identity provider onboarding, or on-call routing. Those gaps are documented
rather than hidden.

**One-line positioning:** OpsPilot is a credible, self-hostable ITSM core and reference
architecture for teams that value control, auditability, and low operating cost — not a
feature-for-feature replacement for ServiceNow or Jira Service Management at enterprise scale.

---

## 1. Project at a glance

| Dimension | Detail |
| --- | --- |
| Product | OpsPilot |
| Category | Multi-tenant IT service management (ITSM) |
| Architecture | Modular monolith, single deployable jar with embedded SPA |
| Backend | Java 21, Spring Boot 4.2.0, Spring Framework 7, Spring Security 7, Spring Data JPA |
| Frontend | React 19.3, TypeScript 7, React Router 7, Vite 8, hand-written CSS |
| Database | PostgreSQL 16 in production profile; H2 in PostgreSQL mode locally |
| Migrations | Flyway, schema at V7 |
| Cache / rate limits | Optional Redis 7 (Lettuce); in-memory fallback |
| Messaging | Transactional outbox; optional Kafka publishing, no bundled consumer |
| Auth | Local credentials, Argon2id, JJWT 0.13, optional TOTP MFA, optional OIDC SSO |
| Observability | Micrometer, Prometheus, Actuator probes, optional OpenTelemetry (OTLP) |
| Packaging | Multi-stage Docker image; single jar; Kubernetes manifests |
| Tests | 75 backend tests (H2, PostgreSQL, OIDC, Redis, scheduler, TOTP, config guard) + Playwright smoke |
| Code size (current tree) | 154 Java main-source files (~10,495 lines), 22 TypeScript/TSX files (~4,416 lines), 7 migrations (~427 lines) |
| API surface | 75 route mappings across 12 controllers |
| Data model | 30 tables, all tenant-owned tables carry `tenant_id` |
| Current runtime | Docker Desktop Kubernetes v1.36.1, 2 API replicas + 1 Redis pod, host PostgreSQL 16 |
| Public demo | Stable HTTPS URL via Tailscale Funnel; shared demo credentials |
| Current cost | $0 for the local and public demo path |
| Production status | Not provisioned; production-shaped artifacts and rehearsals exist |

---

## 2. The problem OpsPilot solves

### 2.1 The operational problem

In many small and mid-sized organisations, IT work is spread across email, chat, spreadsheets, and
a ticket tool nobody fully trusts. The consequences are predictable:

- Requests get lost or duplicated because there is no single queue.
- SLAs are informal, so nobody knows a breach is coming until a user complains.
- Changes are approved in chat, with no record of risk, schedule, or rollback plan.
- Knowledge lives in individuals' heads, so onboarding is slow and repeat issues recur.
- Auditors ask who changed what and when, and the answer is reconstructed after the fact.
- Managed service providers need strict separation between customer tenants, but small tools treat
  tenancy as an afterthought.

OpsPilot addresses these problems as one coherent domain rather than a collection of disconnected
screens.

### 2.2 Who it is for

| User | What they need | How OpsPilot helps |
| --- | --- | --- |
| **Employee / requester** | Report a problem, request equipment or access, see progress | Self-service tickets, service catalogue, comments, notifications, own-ticket scoping |
| **Service desk agent** | A prioritised queue, clear ownership, context, and a repeatable process | Assignment, impact × urgency priority, enforced lifecycle, internal notes, SLA clocks, knowledge |
| **Team lead / service manager** | Visibility, SLA control, workload balance, evidence | Dashboards, SLA policies and calendars, reports and CSV export, audit trail, team assignment |
| **CAB approver** | Assess risk and approve or reject changes | Change requests with implementation/rollback plans, schedule windows, recorded decisions |
| **Tenant administrator** | Manage users, teams, policy, and recovery | User/team administration, tenant settings, MFA enforcement, audited MFA reset |
| **MSP operator** | Serve multiple customers without data leakage | Multiple tenants in one deployment, tenant-scoped data and uniqueness, cross-tenant `404` |
| **Architect / developer** | Understand and extend the system safely | Modular boundaries, ADRs, OpenAPI, integration tests, threat model, deployment assets |
| **Small or regulated team** | Data control and audit evidence without a large SaaS bill | Self-hosted deployment, hash-chained audit, PostgreSQL, Kubernetes or single jar |

### 2.3 Jobs to be done

- “When something breaks, I want one place to report it and a realistic expectation of when it
  will be fixed.”
- “When work arrives, I want it prioritised consistently, not by who shouted loudest.”
- “When an SLA is at risk, I want to know before it breaches.”
- “When a change is risky, I want evidence that the right people approved it.”
- “When an auditor asks, I want a trustworthy trail, not a reconstruction.”
- “When I run IT for several customers, I want one platform without mixing their data.”

---

## 3. What the product does

### 3.1 Tenancy and access control

OpsPilot is multi-tenant by design. Every tenant-owned table carries `tenant_id`; unique constraints
are tenant-scoped, such as `(tenant_id, ticket_number)`, `(tenant_id, email)`, and
`(tenant_id, tag)`. The tenant is bound from the signed JWT on every request. A request body cannot
choose a tenant. Looking up an identifier that belongs to another tenant returns `404`, so the API
does not leak existence.

Roles are fixed and enforced server-side:

| Role | Typical capabilities |
| --- | --- |
| `EMPLOYEE` | Create and view own tickets, comment, use the catalogue, read published knowledge |
| `AGENT` | Work assigned tickets, add internal notes, update assets and changes |
| `LEAD` | Assign work, manage teams, view audit and SLA governance, raise major incidents |
| `APPROVER` | Make CAB decisions |
| `ADMIN` | Tenant administration, users, teams, policy, MFA reset, all tenant data |

The SPA hides actions a user cannot perform, but the API is the enforcement point. This matters:
front-end visibility is cosmetic, not a security control.

### 3.2 Ticketing and incident management

- Incidents and service requests share a ticket model but have distinct creation paths.
- Priority is **derived** from an impact × urgency matrix (P1–P4). Callers cannot set it directly,
  which prevents priority inflation and keeps reporting consistent.
- The lifecycle is enforced in the service:

  ```
  NEW → TRIAGED → ASSIGNED → IN_PROGRESS → RESOLVED → CLOSED
    ├── PENDING_REQUESTER ────────────────┘
    └── PENDING_VENDOR ───────────────────┘
  ```

- `ASSIGNED` and `IN_PROGRESS` are withheld until the ticket has an assignee.
- Tickets can be assigned to a user and/or a team.
- Major incidents can be raised and are visible as such.
- Comments are either requester-visible or internal; employees only ever see their own tickets and
  public comments.
- Search and filtering are cursor-paginated by status, kind, priority, assignee, team, and free
  text.
- Ticket mutations support `ETag` / `If-Match`; a stale version returns `409 Conflict`, preventing
  two agents from silently overwriting each other.

**Why it matters:** the process is not just a set of buttons. Illegal transitions and stale writes
are rejected by the server, so the ticket history remains trustworthy.

### 3.3 SLA governance

- SLA policies are defined per tenant, ticket kind, and priority, with response and resolution
  targets.
- Business calendars define time zone, working days, and working hours. Holidays are supported.
- Clocks are created with the ticket and compute `responseDueAt` and `resolutionDueAt` in business
  time, skipping weekends and outside-hours time.
- Clock states are `running`, `at-risk`, `breached`, and `met`, with remaining minutes.
- `PENDING_REQUESTER` and `PENDING_VENDOR` pause the clock; resuming continues from the paused
  business-time balance.
- A scheduled evaluator refreshes states and emits notifications/outbox events.
- Dashboards and CSV export expose SLA performance by tenant.

**Why it matters:** most “SLA” implementations are simple wall-clock timers. OpsPilot models the
business calendar, pause/resume semantics, and breach detection, which is where real service
management actually gets hard.

### 3.4 Service catalogue and knowledge

- Catalogue items have a category, code, availability flag, and a request-from-catalogue flow.
- Knowledge articles have draft, published, and archived states, revisions, and publish
  permissions.

**Why it matters:** repeatable requests and reusable answers reduce ticket volume and speed up
onboarding. The catalogue turns “I need a laptop” into a structured request rather than an email.

### 3.5 Assets and change management

- Asset models and assets carry lifecycle state, ownership, location, and purchase date.
- Change requests carry risk, schedule window, implementation plan, and rollback plan.
- Only users holding `APPROVER` or `ADMIN` can be assigned as approvers.
- CAB decisions are recorded; changes can be submitted, approved/rejected, and implemented.

**Why it matters:** tickets describe symptoms, but changes and assets explain cause and context.
Keeping them in the same system gives agents and approvers a joined-up view without a separate CMDB
project.

### 3.6 Notifications, reporting, and audit

- A per-user notification inbox with unread counts and read markers.
- Dashboard and SLA reports, plus CSV export for SLA data.
- A hash-chained, append-only audit trail for business actions.

**Why it matters:** users stop asking “any update?” and auditors get evidence rather than
reconstruction. The audit chain makes tampering detectable, not just discouraged.

### 3.7 Security and MFA

- Optional per-user TOTP MFA, compatible with standard authenticator apps.
- Ten recovery codes per enrollment, stored as SHA-256 hashes and spent on first use.
- A short-lived, single-use MFA challenge capped at five attempts.
- A tenant administrator can require MFA for every account **after** enabling MFA on their own
  account.
- Users without an authenticator receive a forced-enrollment challenge instead of tokens.
- Disabling MFA requires the password and a valid factor and revokes active sessions.
- An audited administrator reset is the supported recovery path when a user loses both the
  authenticator and recovery codes.

**Why it matters:** MFA is not a checkbox. The forced-enrollment and recovery paths are where most
implementations break, and they are covered by tests.

### 3.8 Administration

- User and team administration, team membership, and tenant profile view.
- Role assignment and permission enforcement.
- Tenant-wide MFA policy and audited per-user MFA reset.
- Configuration through environment variables, with a strict production profile.

---

## 4. Architecture

### 4.1 Why a modular monolith

OpsPilot deliberately avoids microservices. For a system of this size, a single deployable gives:

- **Transactional consistency** across ticket, SLA, audit, and outbox writes without distributed
  transactions or eventual-consistency puzzles.
- **Simple operations**: one artifact, one database, one set of logs and metrics.
- **Fast local development** and a low barrier for a small team.
- **A clear extraction path**: modules communicate through published Java interfaces and DTOs, so a
  module can be split out later if scale or team boundaries justify it.

The trade-off is that modules share a process and a database. The architecture mitigates this with
explicit rules (below), not with wishful thinking.

### 4.2 Module map

| Module | Owns | Published interface |
| --- | --- | --- |
| `common` | Tenant/current-user context, RFC 9457 errors, cursor pagination, clock, outbox entity + relay contract | Shared types |
| `organization` | Tenants, teams, membership | `OrganizationApi` |
| `identity` | Users, roles, permissions, password hashing, auth, refresh tokens | `IdentityApi`, `AuthService`, `Permissions`, `TokenIssuer` |
| `audit` | Append-only, hash-chained audit events | `AuditService`, `AuditQueryApi` |
| `notification` | Per-user notification inbox | `NotificationService` |
| `sla` | Policies, calendars, clocks, evaluation | `SlaService`, `SlaQueryApi` |
| `ticketing` | Tickets, lifecycle, comments, catalogue, stats | `TicketService`, `TicketQueryApi`, `TicketingDtos` |
| `knowledge` | Articles, revisions, publishing | `KnowledgeService`, `KnowledgeDtos` |
| `assets` | Assets, models, change requests, CAB approvals | `AssetService`, `AssetDtos` |
| `apps/api` | Composition root: controllers, filters, security, seed, SPA fallback | — |

Rules:

1. A module depends only on another module's **published interface**, never on its repositories or
   entities.
2. Cross-module side effects go through the **transactional outbox**, not direct calls, unless the
   call is a synchronous query needed to serve a request.
3. The composition root owns HTTP concerns. Business modules do not import Spring MVC types beyond
   validation annotations.

### 4.3 Request lifecycle

1. `CorrelationIdFilter` assigns or propagates a correlation id into MDC and the response.
2. `LoginRateLimitFilter` rejects excess login, refresh, or MFA attempts before credential work.
3. `JwtAuthenticationFilter` validates the bearer token and binds `TenantContext` and
   `CurrentUserContext`; both are cleared in a `finally` block.
4. The controller delegates to a module service. Services re-check permissions.
5. The service mutates aggregates in a transaction, records an audit event, and writes outbox rows
   in the same transaction.
6. The controller maps the result to a DTO and sets `ETag` for versioned resources.
7. `ProblemDetailsAdvice` translates exceptions into `application/problem+json` with `type`, `title`,
   `status`, `detail`, `code`, and `correlationId`.

### 4.4 Data model

The schema has 30 tables. Principal relationships:

```
tenant ─┬─< app_user ──< user_role >── role
        ├─< team ──< team_member
        ├─< business_calendar ──< sla_policy ──< sla_clock >── ticket
        ├─< service_catalog_item ──< ticket
        ├─< ticket ──< ticket_comment
        ├─< asset ──< asset_model
        ├─< change_request ──< change_approval
        ├─< knowledge_article ──< article_revision
        ├─< notification
        ├─< audit_event
        └─< outbox_event
```

Additional tables cover refresh tokens, idempotency records, ticket/change sequences, MFA
recovery codes and challenges, and the non-tenant `scheduler_lease` coordination table. Migrations
are forward-only Flyway files V1–V7.

### 4.5 Consistency and events

- **Transactions:** each command runs in one database transaction.
- **Optimistic locking:** JPA `@Version` plus HTTP `ETag` / `If-Match` protects concurrent ticket
  mutations.
- **Audit:** an audit row is written in the same transaction as the business change and linked to
  the tenant's previous hash.
- **Outbox:** business events are rows committed atomically with the change. A scheduled relay marks
  them published and optionally publishes to Kafka, avoiding the dual-write problem.
- **Idempotency:** unsafe requests may carry an idempotency key; the stored outcome is replayed
  instead of re-applying the command.
- **Scheduler lease:** the outbox relay and SLA evaluator acquire a TTL lease so replicas do not run
  duplicate jobs. If a replica dies, another takes over after the lease expires.

### 4.6 Scaling notes

- Sessions are stateless JWTs, so API replicas can scale horizontally.
- The Kubernetes HPA runs 2–6 replicas at 70% CPU.
- Schedulers coordinate through the database lease.
- Outbox delivery is at-least-once; consumers must be idempotent.
- Hot-path indexes cover `(tenant_id, status)`, `(tenant_id, assignee_id)`, `(tenant_id,
  occurred_at)`, and `(tenant_id, resolution_due_at)`.
- Read replicas can be added for query endpoints because requests do not depend on in-memory
  session state.

---

## 5. Technology stack in detail

### 5.1 Backend

| Technology | Version | Role | Why it was chosen |
| --- | --- | --- | --- |
| Java | 21 (Temurin) | Runtime | Modern LTS with records, pattern matching, virtual threads available; broad ecosystem |
| Spring Boot | 4.2.0 | Application framework | Mature security, data, validation, actuator, and testing support |
| Spring Framework | 7 | Core | Dependency injection, MVC, transactions |
| Spring Security | 7 | Auth and authorization | Filter chain, method security, password encoders, headers |
| Spring Data JPA / Hibernate | Boot-managed | Persistence | Aggregate mapping, optimistic locking, derived queries |
| Flyway | Boot-managed | Schema migrations | Versioned, repeatable schema changes with startup validation |
| PostgreSQL | 16 | Primary database | Strong consistency, mature operations, tenant-scoped constraints, JSON-free relational clarity |
| H2 | Boot-managed | Local/dev database | Zero-install local run in PostgreSQL compatibility mode |
| Redis / Lettuce | 7 | Shared rate-limit counters | Cross-replica auth budgets; graceful in-memory fallback |
| JJWT | 0.13.0 | JWT issuance/validation | Explicit, auditable token handling |
| BouncyCastle | 1.87 | Argon2id support | Strong password hashing beyond BCrypt defaults |
| springdoc-openapi | 3.2.1 | OpenAPI 3 / Swagger | Contract visibility and client generation |
| Micrometer / Prometheus | Boot-managed | Metrics | Standard dimensional metrics and business gauges |
| OpenTelemetry / OTLP | Boot-managed | Tracing | Optional distributed tracing without forcing a collector |
| Spring Kafka | Boot-managed | Optional outbox publishing | Integration path without requiring Kafka locally |
| Maven | 3.9+ | Build | Multi-module reactor with reproducible builds |

### 5.2 Frontend

| Technology | Version | Role |
| --- | --- | --- |
| React | 19.3 | UI components and state |
| TypeScript | 7.0 | Type safety across API contracts and UI |
| React Router | 7.18 | Client-side routing |
| Vite | 8.4 | Dev server and production build |
| Hand-written CSS | — | No UI kit dependency; full control over the visual system |
| Playwright | 1.65 | Browser smoke tests (Chromium) |

The SPA is copied into `apps/api/src/main/resources/static` at build time and served by Spring Boot.
Unknown non-API routes fall forward to `index.html`. This gives a **single-artifact deployment**:
there is no separate frontend server or CDN to operate.

### 5.3 Data and consistency

- 30 tables, 5 Flyway migrations, tenant-scoped uniqueness.
- Transactional outbox, idempotency records, optimistic locking.
- Hash-chained audit events.
- Scheduler lease for background work.
- Cursor pagination with bounded page sizes.

### 5.4 Security stack

- Argon2id password hashing.
- 15-minute JWT access tokens; 256-bit refresh tokens stored only as SHA-256 hashes.
- Refresh rotation, reuse detection, and token-family revocation.
- `HttpOnly`, `SameSite=Strict` refresh cookie scoped to `/api/v1/auth`.
- Double-submit CSRF on refresh/logout.
- Persistent failed-login counters and temporary lockout.
- Per-source rate limits, optionally shared through Redis.
- TOTP MFA with hashed recovery codes and single-use challenges.
- CSP, HSTS, `X-Frame-Options: DENY`, `Referrer-Policy`, `Permissions-Policy`.
- RFC 9457 problem details without stack traces.
- Actuator limited to health, info, and Prometheus.

### 5.5 Delivery and operations

| Area | Technology / artifact |
| --- | --- |
| Container | Multi-stage Dockerfile: Node 22 build, Maven 3.9/Temurin 21 build, Temurin 21 JRE Alpine runtime |
| Runtime hardening | Non-root user, read-only root filesystem, dropped capabilities, `RuntimeDefault` seccomp |
| Orchestration | Kubernetes Deployment, Service, Ingress, HPA, PDB, NetworkPolicy, ServiceMonitor |
| Local orchestration | Docker Desktop Kubernetes with LoadBalancer on `localhost:80` |
| Local edge proxy | nginx 1.30 TLS 1.2/1.3 in front of the compose API: per-IP request/connection quotas, 2 MB body and 8 KB header limits, HSTS, problem+json rejections |
| Data durability | Local PostgreSQL 16 WAL archiving, `pg_basebackup`, and a timestamp-target restore drill |
| Secrets | Environment variables, gitignored `.env`, and a tracked compose template; `prod` guard; SOPS/age path documented but not installed |
| Public demo | Tailscale Funnel (stable HTTPS) or Cloudflare quick tunnel (disposable fallback) |
| Metrics / alerts | Prometheus, Alertmanager, Grafana dashboard, SLO recording and burn-rate rules; 13 alerts with severity and runbook links |
| Load testing | k6 authenticated read-path script |
| CI | GitHub Actions: JDK 21, Node 22, Maven verify, Playwright, Trivy image scan, compose smoke, alert delivery drill |
| Supply chain | Image digest pinning script and rollback script |

---

## 6. Security engineering

### 6.1 Threat model in brief

The threat model is STRIDE-style and scoped to the API, SPA, and data stores. Assets include tenant
data, credentials and refresh tokens, the audit trail, SLA and approval records, signing keys, and
outbox events. Trust boundaries are the browser (untrusted), the API (trusted), the database
(trusted but network-isolated), and optional Kafka (outside the transaction boundary).

Principal threats and mitigations:

| Threat | Mitigation | Residual risk |
| --- | --- | --- |
| Cross-tenant access | Tenant from JWT only; tenant-qualified queries; `404` on cross-tenant ids; integration tests | A missed predicate in new code; database RLS would add defense in depth |
| Stolen bearer token | 15-minute TTL; refresh cookie unreadable by JavaScript | Token valid until expiry; no denylist |
| Refresh-token replay | Hashed, rotated, revoked; reuse revokes the token family | Detection depends on stored-hash lookup and log alarms |
| Credential stuffing | Argon2id, generic errors, lockout, per-source rate limits, optional TOTP | Redis outage falls back to per-instance counters; edge bot protection still needed |
| Authenticator loss | Ten hashed recovery codes; admin reset | Admin reset is a high-trust operation |
| Privilege escalation | Server-side permission checks; fixed roles | Admin compromise is total for the tenant |
| XSS token theft | Access token in `sessionStorage`; React escaping | XSS can act as the user while the tab is open |
| CSRF | `SameSite=Strict`, narrow cookie path, CORS allowlist, Origin guard, CSRF token | A same-origin compromised script can read the CSRF cookie |
| SQL injection | JPA/parameterized queries | Low |
| Audit tampering | SHA-256 chain with previous-hash linkage | A database administrator can rewrite the whole chain; external anchoring is required |
| Event loss/duplication | Transactional outbox, at-least-once delivery, lease | Failover can replay a batch; consumers must be idempotent |
| Enumeration | Uniform `404`, generic auth errors, no stack traces | Timing differences remain possible |
| Resource exhaustion | Bounded pages, validation, auth rate limits, and edge per-IP request/connection quotas with a 2 MB body and 8 KB header limit | Edge quotas are per address on one proxy; no signature-based WAF; a distributed flood needs upstream DDoS protection |

### 6.2 Authentication and session lifecycle

1. The user submits tenant slug, email, and password.
2. The password is verified against an Argon2id hash.
3. If MFA is enabled, a short-lived challenge is issued instead of tokens.
4. On success, a 15-minute access token is returned and a rotating refresh token is set as an
   `HttpOnly` cookie.
5. Refresh rotates the token; reusing a revoked token revokes the user's remaining token family.
6. Logout revokes the refresh token and clears the cookie.

The access token lives in `sessionStorage`, not `localStorage`, which limits persistence. The
refresh token is never readable by JavaScript. CSRF is required for refresh and logout.

### 6.3 Federated identity and step-up

OIDC authorization-code sign-in with PKCE is optional per tenant, and OpsPilot remains its own token
issuer. Identity is `(issuer, subject)`; a verified email is an attribute, never a linking key.
Tenant routing uses an explicit `tenant` claim when present, otherwise one verified email domain per
tenant with optional hosted-domain (`hd`) corroboration. Per-tenant modes are `DISABLED`,
`LINK_ONLY`, and `AUTO_PROVISION`; auto-provisioning never claims an existing local account by email.
Users can link and unlink while signed in, and unlinking is refused when it would leave a
password-less tenant without a federated administrator. Callbacks return a single-use exchange code,
so tokens never appear in a URL. State, nonce, PKCE, issuer, and signature are validated; failures
are audited. See [ADR 0008](adr/0008-oidc-identity-federation.md).

Changing a tenant MFA or SSO policy, or resetting another user's second factor, requires a recent
confirmation. `POST /api/v1/auth/step-up` accepts the password, or a TOTP/recovery code when MFA is
enabled, and returns a five-minute token bound to the user and tenant. The token carries no roles and
is rejected by the bearer filter, so it cannot authenticate an API request.

### 6.4 MFA design

- TOTP: RFC 6238, SHA-1, six digits, 30-second step, ±1 step skew.
- Enrollment: pending secret becomes active only after a valid code.
- Recovery: ten single-use codes, SHA-256 hashed, spent on first use.
- Challenge: opaque, stored as SHA-256 hash, five-minute lifetime, maximum five attempts.
- Tenant policy: an admin with active MFA can require MFA for everyone; users without a factor get a
  forced-enrollment challenge instead of tokens.
- Recovery path: an admin can reset a user's MFA; the reset is audited.
- Guard rail: disabling MFA is blocked while the tenant requires it.

### 6.5 Tenant isolation

Tenant isolation is enforced at multiple layers:

- The JWT carries the tenant; request bodies cannot choose it.
- Repositories and services require tenant context.
- Unique constraints are tenant-scoped.
- Cross-tenant reads return `404`, not `403`, to avoid existence leaks.
- Context is cleared in a `finally` block to prevent thread-pool leakage.
- Integration tests exercise cross-tenant `404`s.

**Honest boundary:** this is application-level isolation in a shared schema. A database
administrator can still see all tenants. For higher assurance, add PostgreSQL row-level security or
per-tenant schemas/databases.

### 6.6 Audit integrity

Each audit event includes the previous event hash for the tenant, and its own hash is computed over
the event content and previous hash. Modifying or deleting a row breaks continuity. This makes
tampering detectable, but not impossible for someone with full database control; production should
anchor hashes to external immutable storage.

### 6.7 Production guard

The `prod` profile refuses to start when:

- the JWT secret is shorter than 32 bytes or contains a development marker;
- cookies are not secure;
- demo seeding is enabled;
- allowed origins are blank or contain localhost;
- the database URL is H2.

This turns a misconfigured deployment into a startup failure instead of a silently insecure
service. OpenAPI and Swagger UI are disabled by default in production.

### 6.8 Edge protection

`platform/edge` is an nginx 1.30 reverse proxy for the compose stack. It terminates TLS 1.2/1.3 on
`https://localhost:8443`, redirects plain HTTP, and applies per-IP quotas before requests reach the
API:

| Control | Value |
| --- | --- |
| Auth request quota | 5 r/s, burst 10 per IP |
| General request quota | 50 r/s, burst 100 per IP |
| Concurrent connections | 20 (auth) / 50 (general) per IP |
| Body / header limits | 2 MB body, 8 KB header line |
| Timeouts | 10 s body/header read, 30 s keep-alive |
| Rejections | problem+json: `payload_too_large` 413, `rate_limited` 429, `connection_limited` 503, `edge_bad_request` 400 |

It also sets HSTS, framing, content-type, and referrer headers and hides the nginx version. The API
trusts `X-Forwarded-For` only in this compose deployment and is bound to `127.0.0.1:8080` locally, so
audit and the application limiter see the caller. A recorded 19-check drill verified TLS, the
redirect, the headers, every rejection path, the SPA, login, incident creation, and ticket listing
([`evidence/ws2-edge.md`](evidence/ws2-edge.md)).

This is not a WAF. There are no ModSecurity rules, body inspection, or bot signals, and the quotas
are per proxy instance and per address. A public deployment still needs a signature-based gateway
and upstream DDoS protection; the local certificate is self-signed.

---

## 7. Reliability, operations, and delivery

### 7.1 Test strategy

The documented suite contains **75 backend tests**:

| Suite | Count | What it proves |
| --- | --- | --- |
| H2 API integration | 17 | Full HTTP flows, auth, MFA, step-up, tenancy, SLA, ETag, headers, metrics |
| PostgreSQL API integration | 18 | Same flows plus Flyway and seed against real PostgreSQL 16 |
| OIDC federation | 16 | PKCE flow, state/nonce/replay, tenant mapping and domain fallback, linking, unlinking, lockout guards, policy confirmation |
| Auth rate limit | 4 | Fixed windows, RFC 9457 `429`, passthrough, OIDC and step-up limits |
| Redis limiter | 1 | Two instances share one counter and TTL |
| Scheduler lease | 2 | One owner, second blocked, expired lease takeover |
| Business calendar | 9 | Working hours, weekends, time-zone edges |
| Ticketing rules | 3 | Priority derivation and lifecycle transitions |
| TOTP | 3 | RFC 6238 vector, skew, malformed codes |
| Production config guard | 2 | Rejects unsafe config; accepts safe config |

The PostgreSQL and Redis suites use Testcontainers and skip automatically when Docker is
unavailable. Playwright covers the primary browser flow: login, dashboard, tickets, audit, SLA, and
knowledge. Three recorded drills sit outside the backend total: the edge proxy (`scripts/edge-drill.py`,
19 checks), PostgreSQL PITR (`scripts/pitr-drill.py`, 12 checks), and alert delivery
(`scripts/alert-drill.py`, 17 checks). They are evidence for their workstreams, not additional unit
tests.

### 7.2 CI pipeline

GitHub Actions runs two jobs:

1. **Build, test, browser smoke**
   - JDK 21 and Node 22 with dependency caching.
   - Build the SPA and embed it into the API resources.
   - `mvn -B verify` (H2 + PostgreSQL Testcontainers).
   - Start the packaged jar with an in-memory H2 database.
   - Run Playwright Chromium against it.
2. **Container build, scan, and PostgreSQL smoke**
   - Build the runtime image.
   - Scan with Trivy for HIGH/CRITICAL vulnerabilities.
   - Start the PostgreSQL compose stack.
   - Verify the SPA, login, and dashboard report over HTTP.
   - Validate the alert rules and rehearse Alertmanager delivery with `scripts/alert-drill.py`.

### 7.3 Observability

- `/actuator/health/liveness` and `/actuator/health/readiness` for Kubernetes probes.
- `/actuator/prometheus` for metrics.
- Business gauges: outbox pending count, oldest pending age, SLA clocks by state.
- HTTP/JVM metrics through Micrometer.
- Optional ECS JSON logging (`json` profile) and OTLP tracing (`tracing` profile).
- Correlation IDs in logs and responses.

The observability bundle includes:

| Alert | Condition |
| --- | --- |
| `OpsPilotDown` | scrape target unreachable for 2m |
| `OpsPilotHighErrorRate` | 5xx ratio above 5% for 5m |
| `OpsPilotLatencyHigh` | p95 above 2s for 10m |
| `OpsPilotOutboxBacklog` | >100 pending events for 10m |
| `OpsPilotOutboxStalled` | oldest pending event older than 5m |
| `OpsPilotSlaBreaches` | any SLA clock breached for 5m |
| `OpsPilotSchedulerInactive` | no lease acquired for 15m |
| `OpsPilotAuthRateLimited` | sustained auth throttling |
| `OpsPilotRedisRateLimiterDegraded` | Redis fallback observed |
| `OpsPilotHeapPressure` | heap above 90% for 10m |

SLO recording rules assume a 99.9% monthly availability objective and 1.5s p95 latency objective;
these are starting points, not certified targets.

Every alert carries a `severity` label and a `runbook_url` that resolves to a runbook subsection;
severity, ownership, escalation, and response targets are defined in [`alerting.md`](alerting.md).
A recorded drill validated both rule files with `promtool`, the configuration with `amtool`, and
delivered a synthetic critical alert plus its resolution to a disposable webhook in 1013 ms (17/17
checks, [`evidence/ws5-alerting.md`](evidence/ws5-alerting.md)). The checked-in receiver still drops
notifications, so this proves wiring, not on-call coverage.

### 7.4 Kubernetes and production-shaped deployment

The manifests include:

- Namespace, ConfigMap, and secret references.
- Deployment with 2 replicas, rolling updates, non-root user, read-only root filesystem, dropped
  capabilities, and `RuntimeDefault` seccomp.
- Liveness and readiness probes.
- Service, Ingress with TLS, HPA (2–6 replicas at 70% CPU), and PodDisruptionBudget.
- NetworkPolicy restricting ingress and egress (DNS, Redis, PostgreSQL, HTTPS, OTLP).
- ServiceMonitor for Prometheus Operator.
- Daily PostgreSQL logical backup CronJob with a 20Gi volume and seven-day retention.
- External Secrets template for a real secret manager.

This is a **starting point**, not a turnkey platform. It still needs a registry, managed PostgreSQL,
managed Redis, DNS/TLS, secret manager, alert receiver, and staging validation.

### 7.5 Release and recovery procedures

- `scripts/production-preflight.ps1` rejects unsafe configuration before deployment.
- `scripts/pin-image.ps1` resolves and pins an immutable image digest and waits for rollout.
- `scripts/rollback.ps1` performs `kubectl rollout undo` and reports pods.
- PostgreSQL logical dump/restore was rehearsed into a disposable database.
- A local WAL-archive/base-backup drill restored a deleted row to a target timestamp and excluded
  later writes ([`evidence/ws3-pitr.md`](evidence/ws3-pitr.md)); provider PITR and an app-schema
  restore remain open.
- Flyway migrations are forward-only; destructive changes require a backup/PITR restore, not a
  rollback.
- Alert delivery was rehearsed through the Alertmanager API to a webhook receiver, including the
  resolved notification and the `runbook_url` annotation
  ([`evidence/ws5-alerting.md`](evidence/ws5-alerting.md)).

### 7.6 Current deployment

| Layer | Current state |
| --- | --- |
| Orchestrator | Docker Desktop Kubernetes v1.36.1 |
| API | 2 replicas, ready, behind a LoadBalancer |
| Cache | 1 in-cluster Redis pod |
| Database | Disposable PostgreSQL 16 container on host port `55433`, Flyway V7 |
| Local URL | `http://localhost` |
| Public URL | Stable `https://<machine>.<tailnet>.ts.net` via Tailscale Funnel |
| Image | Locally built `localhost:5001/opspilot-api:dev` from the packaged jar |
| Demo data | Two tenants (`acme`, `globex`), nine users, three teams, catalogue, tickets, assets, changes, articles |

The public demo is a real Kubernetes deployment, but it is not production: plain HTTP internally,
demo seeding enabled, shared credentials, no WAF, no SLA, and no managed data services.

---

## 8. What makes OpsPilot special

### 8.1 The differentiators

#### 1. Tenant isolation as an invariant

Many small ITSM tools add a `tenant` column and call it multi-tenancy. OpsPilot treats the tenant as
a security boundary: it comes from the JWT, it is required by repositories and services, unique
constraints are tenant-scoped, cross-tenant lookups return `404`, and context is cleared after each
request. The integration tests exercise cross-tenant behavior rather than assuming it.

**Why it is special:** it makes the system credible for MSPs and internal platforms where one
accidental query could expose another customer.

#### 2. Security depth beyond the demo

A typical portfolio project stops at login and a JWT. OpsPilot implements the parts that make
sessions survivable in the real world: refresh rotation, reuse detection, token-family revocation,
CSRF, lockout, Redis-shared rate limits, TOTP MFA, hashed recovery codes, forced enrollment,
tenant-wide policy, audited reset, secure headers, and a production config guard.

**Why it is special:** the security model is coherent end to end, including recovery and
enforcement edge cases.

#### 3. Tamper-evident audit

Audit events are append-only and hash-chained. A modified or deleted row breaks continuity.

**Why it is special:** it turns “we have logs” into “we can detect tampering,” which matters for
change governance and incident investigations.

#### 4. Correctness under concurrency and failure

Optimistic locking, idempotency keys, a transactional outbox, and a database scheduler lease are
not features users see, but they prevent the classic failures: lost updates, duplicated commands,
events that exist without their business change, and schedulers running twice.

**Why it is special:** these are distributed-systems concerns implemented inside a monolith
without the operational cost of a broker or a separate scheduler service.

#### 5. Business-time SLA engine

The SLA engine models calendars, time zones, working hours, holidays, pause/resume, at-risk states,
and breach detection.

**Why it is special:** it handles the messy reality of service contracts instead of a naive timer.

#### 6. Modular monolith with explicit contracts

Nine business modules communicate through published interfaces and DTOs. The composition root owns
HTTP, security, and scheduling. ADRs record the trade-offs.

**Why it is special:** it gives most of the maintainability benefits associated with microservices
without the network, deployment, and consistency costs.

#### 7. Operability and production guardrails

Probes, metrics, SLO rules, alerts, hardened Kubernetes manifests, backups, preflight checks, digest
pinning, rollback, CI scanning, and a fail-fast production profile.

**Why it is special:** the project is designed to be operated, not just demonstrated.

#### 8. Single artifact, zero-cost deployability

The SPA is embedded in the API jar. The same artifact runs on a laptop with H2, in Docker Compose
with PostgreSQL, or on Kubernetes. The current demo costs $0 and is reachable from a phone.

**Why it is special:** it removes the usual gap between “works on my machine” and “someone can
actually use it.”

#### 9. Transparency about limits

The README, threat model, and production checklist explicitly state what is missing or not yet
production-grade: production OIDC onboarding, WAF, provider PITR, managed Redis HA, a managed secret
store, a real alert receiver, attachments, external consumers, capacity certification, and pen
testing.

**Why it is special:** it makes the project trustworthy. There is no pretending that a local
Kubernetes cluster is a production service.

### 8.2 Comparison with other options

The comparison below is qualitative. OpsPilot is not a feature-for-feature competitor to mature
commercial suites; it is a different kind of product.

| Dimension | OpsPilot | ServiceNow | Jira Service Management | Freshservice / Zendesk | osTicket / GLPI | In-house build |
| --- | --- | --- | --- | --- | --- | --- |
| Deployment | Self-hosted jar / Kubernetes; local demo | Vendor SaaS / private cloud | SaaS / Data Center | SaaS | Self-hosted | Whatever you build |
| Cost | $0 for the demo path; infra cost only | High enterprise licensing | Per-agent SaaS | Per-agent SaaS | Low / open source | Engineering time + ops |
| Multi-tenancy | First-class, application-enforced | Strong, enterprise-grade | Strong | Strong | Limited / add-on | Usually bolted on |
| ITSM breadth | Incidents, requests, catalogue, SLA, assets, changes/CAB, knowledge | Very broad | Broad | Broad | Basic to moderate | Varies |
| Security engineering | Argon2id, refresh rotation, CSRF, MFA, lockout, rate limits, prod guard | Mature, certified | Mature | Mature | Varies | Varies |
| Audit integrity | Hash-chained, append-only | Strong audit | Strong audit | Audit logs | Basic logs | Usually basic |
| Extensibility | Published module interfaces; Kafka outbox option | Marketplace, workflows, integrations | Atlassian ecosystem | Integrations | Plugins | Unlimited but costly |
| Operations | Probes, metrics, SLOs, K8s, backups, preflight | Managed | Managed | Managed | Self-managed | Self-managed |
| Customisation | Code-level, transparent | Low-code workflows | Workflows/apps | Configurable | Plugins/code | Unlimited |
| Enterprise ecosystem | Small / reference-grade | Very large | Very large | Large | Small | None |
| Best fit | SMB/internal IT, MSP core, reference architecture, learning | Large enterprise | Atlassian organisations | SaaS-first SMB/mid-market | Budget self-hosting | Unique needs with a team |

### 8.3 Where mature products still win

OpsPilot does not claim to beat established platforms on:

- **Integrations and marketplace**: hundreds of connectors, identity providers, monitoring tools,
  asset discovery, and communication channels.
- **Workflow builders**: visual automation, custom forms, and no-code administration.
- **CMDB and discovery depth**: automated asset discovery, dependency mapping, and service graphs.
- **Reporting and AI**: mature analytics, forecasting, virtual agents, and knowledge suggestions.
- **Compliance certifications**: SOC 2, ISO 27001, FedRAMP, and contractual SLAs.
- **Global support and scale**: proven multi-region operation, large tenant counts, and 24/7 support.
- **Mobile and accessibility**: polished native apps and mature accessibility programmes.

### 8.4 Positioning

OpsPilot is best understood as:

- a **self-hostable ITSM core** for teams that want control and auditability without a large SaaS
  contract;
- a **reference architecture** showing how to build a secure, tenant-aware Spring Boot system with
  real operational discipline;
- a **starting point** for an MSP or internal platform team that needs a coherent domain model and a
  clear path to production.

It is not a drop-in replacement for ServiceNow at enterprise scale, and it should not be sold as
one.

---

## 9. How OpsPilot is useful to users

### 9.1 By role

| Role | Concrete benefits |
| --- | --- |
| **Employee** | One place to report issues and request equipment/access; visibility of status and comments; notifications instead of chasing; realistic SLA expectations |
| **Agent** | Prioritised queue; clear ownership and team; enforced process; internal notes; SLA countdown; knowledge at the point of work; asset and change context |
| **Team lead** | Workload visibility; SLA governance; team assignment; audit evidence; CSV exports for reviews |
| **CAB approver** | Risk, schedule, implementation, and rollback information in one place; recorded decisions |
| **Admin** | User/team management; tenant policy; MFA enforcement; audited recovery; configuration guardrails |
| **MSP operator** | Multiple tenants in one deployment; tenant-scoped data and constraints; cross-tenant 404s; one operational footprint |
| **Architect/developer** | Clear module boundaries; ADRs; OpenAPI; integration tests; reproducible deployment; extension path |
| **Regulated team** | Self-hosting; data control; tamper-evident audit; explicit security posture; documented residual risk |

### 9.2 By scenario

**Small internal IT team.** Replace email and spreadsheets with a single queue, a catalogue, and SLA
visibility. Run the jar or a small Kubernetes deployment; no SaaS procurement.

**Managed service provider.** Host one deployment for several customers. Tenant isolation,
tenant-scoped uniqueness, and cross-tenant `404`s reduce the risk of mixing customer data. The
operational tooling (probes, metrics, backups, rollback) is designed for repeated deployments.

**Platform engineering team.** Use the ticket, change, asset, and knowledge model as a base for
internal service management. Extend modules through published interfaces or add a Kafka consumer for
integration.

**Regulated or privacy-sensitive organisation.** Keep data on infrastructure you control, with a
hash-chained audit trail and a security model that includes MFA, lockout, and rate limiting. Add the
missing production controls (production OIDC onboarding, WAF, PITR, secret manager) before handling
real data.

**Portfolio, teaching, or evaluation.** Demonstrate a full-stack system with real security,
concurrency, and operational concerns, not just CRUD screens. The code, ADRs, threat model, and
rehearsal notes are all inspectable.

### 9.3 Value levers

- **One system of record** instead of scattered email, chat, and spreadsheets.
- **Consistent prioritisation** through the impact × urgency matrix.
- **Fewer SLA surprises** through business-time clocks and at-risk states.
- **Accountability** through assignment, lifecycle enforcement, and audit.
- **Faster onboarding** through catalogue and knowledge.
- **Audit readiness** through append-only, hash-chained events.
- **Lower operating cost** through a single artifact and a $0 demo path.
- **Data control** through self-hosting.
- **Extensibility** through modular interfaces and an outbox integration path.

These are qualitative benefits. No ROI figure is claimed because it would depend on ticket volume,
staffing, and the process being replaced.

---

## 10. Current deployment and access

### 10.1 What is running

- Docker Desktop Kubernetes v1.36.1 on the workstation.
- Two OpsPilot API replicas and one Redis pod, all ready.
- PostgreSQL 16 in a disposable host container, schema at Flyway V7.
- LoadBalancer service exposed on `http://localhost`.
- Stable public HTTPS URL via Tailscale Funnel.
- Demo data for two tenants: `acme` and `globex`.

### 10.2 Demo accounts

All demo users share the password `Passw0rd!`. The login page exposes one-click chips for the main
accounts.

| Tenant | Account | Role |
| --- | --- | --- |
| `acme` | `admin@acme.test` | Administrator |
| `acme` | `lead@acme.test` | Team lead |
| `acme` | `agent@acme.test` | Agent |
| `acme` | `employee@acme.test` | Employee |
| `acme` | `approver@acme.test` | CAB approver |
| `globex` | `admin@globex.test` | Administrator |

**Warning:** the public demo has shared credentials and synthetic data. Anyone with the URL can sign
in as an administrator and change demo records. Do not load real customer data, real email
addresses, or real credentials.

### 10.3 Operating the demo

- Local URL: `http://localhost`
- Public URL: stable `https://<machine>.<tailnet>.ts.net` while the workstation, Docker Desktop, and
  Tailscale are running.
- Start after a reboot: Docker Desktop starts at sign-in; if not, run `docker desktop start`, then
  `scripts/stable-demo.ps1` if the public origin needs to be re-registered.
- Disable public access: `scripts/stable-demo.ps1 -Disable`.
- The Cloudflare quick-tunnel script is a fallback when Tailscale is unavailable.
- The demo is free; Tailscale's Personal plan is licensed for non-commercial use.

### 10.4 What is real vs rehearsal

| Claim | Reality |
| --- | --- |
| Kubernetes deployment | Real, on Docker Desktop Kubernetes |
| Public HTTPS access | Real, through Tailscale Funnel; demo-only |
| PostgreSQL migration | Real, Flyway V7 |
| MFA and tenant policy | Implemented and exercised end to end |
| Playwright browser flow | Passed against the public URL |
| Production cloud deployment | **Not done** |
| Managed PostgreSQL PITR | **Rehearsed locally**; a database-level WAL restore worked, provider PITR is not tested |
| Managed Redis HA | **Not done**; single in-cluster Redis |
| OIDC/SSO | Implemented and locally validated, including email-domain mapping, unlink, break-glass, and step-up; production provider onboarding **not done** |
| Break-glass recovery | Drill recorded against PostgreSQL and the local Keycloak fixture; not a customer environment |
| Step-up confirmation | Implemented; API tests and a browser check recorded |
| WAF/bot protection | **Not implemented**; the compose edge proxy adds TLS, per-IP quotas, and size limits |
| Real alert routing | **Rehearsed locally**; 17-check delivery drill, but the checked-in receiver still drops notifications |
| Secret handling | Environment variables with a gitignored `.env`; no managed vault |
| Capacity/failover certification | **Not done**; local load rehearsal only |

---

## 11. Limitations and production gaps

These are deliberate scope boundaries, documented so they are not mistaken for completed work.

### 11.1 Product gaps

- **OIDC/SSO is implemented but not production-onboarded.** Authorization-code + PKCE, explicit
  `(issuer, subject)` account linking, per-tenant policy, audit, verified email-domain tenant
  mapping, self-service unlink, break-glass recovery, and step-up confirmation are in place and
  tested against a local Keycloak realm. A customer identity provider, external authentication
  review, and a provider-outage drill in a real environment remain.
- **No attachments or email ingestion.** Comments are text only; there is no malware scanning
  because there are no attachments.
- **No full-text search engine.** Ticket search is a bounded database query.
- **No custom fields or visual workflow builder.** The domain model is code-defined.
- **No native mobile app.** The SPA is responsive and usable on a phone, but it is not a native app.
- **Browser coverage is a smoke suite.** Playwright covers the primary flow, not cross-browser or
  accessibility regression.

### 11.2 Platform and operations gaps

- **No signature-based WAF or bot protection.** The local compose stack has a TLS reverse proxy with
  quotas (`platform/edge`), but no request-inspection rules; a public deployment also needs gateway
  WAF and bot controls.
- **General API quotas exist only at the edge.** The compose edge proxy enforces per-IP request and
  connection quotas plus size limits; the application itself limits only auth endpoints, and a
  multi-replica deployment needs a shared gateway or store.
- **No managed secrets vault in the current deployment.** The compose and Kubernetes paths read
  environment variables; `.env` is gitignored and `platform/docker/.env.example` holds placeholders.
  The `prod` guard rejects development defaults. SOPS/age is documented as the encrypted-Git path but
  is not installed, and the production manifest includes an External Secrets template.
- **No provider PITR.** A local WAL-archive/base-backup drill restored a deleted row to a timestamp;
  it proves the mechanics, not off-host durability, managed failover, or an app-schema restore.
- **No managed Redis HA.** The in-cluster Redis is a single replica and non-persistent; the API
  falls back to per-instance counters if it is unavailable.
- **No capacity or failover certification.** A local 20-VU read-path rehearsal passed; that is not a
  staging load test.
- **No external penetration test.** The threat model is a lightweight STRIDE-style analysis, not a
  formal audit.
- **No real alert receiver.** All 13 alerts carry severity and runbook links, and a synthetic alert
  and its resolution reached a local webhook in a recorded drill. The checked-in Alertmanager
  receiver still drops notifications; there is no rota, paging provider, or acknowledgement
  tracking.
- **No production cloud environment.** No registry, cluster, managed database, DNS/TLS, or secret
  manager has been provisioned.

### 11.3 Security residuals

- The TOTP secret is stored on the user row and is **not encrypted at rest**. Protect the database
  accordingly.
- A database administrator can rewrite the audit chain; anchor hashes externally for stronger
  evidence.
- An XSS bug can act as the user while the tab is open, despite `sessionStorage` and React escaping.
- Admin compromise is total for the tenant.
- Tenant isolation is application-level in a shared schema; database RLS or per-tenant databases
  would add defense in depth.
- Refresh-token reuse detection is only as good as the stored-hash lookup and log alarms.

### 11.4 Production blockers

Before handling real users or data, the following are required:

1. Production OIDC/SSO onboarding with a customer identity provider.
2. Managed PostgreSQL with PITR and tested restore; a local database-level drill is recorded.
3. Managed Redis with HA and authentication.
4. Secrets from a secret manager; environment variables and a gitignored `.env` are the current step.
5. Public TLS/DNS/ingress and signature-based WAF/bot protection; the local edge uses a self-signed
   certificate and has no inspection rules.
6. Real alert routing and an on-call escalation policy; a local delivery drill is recorded.
7. Staging load, failover, and rollback drills.
8. External security review/penetration test.
9. Data retention and privacy review.
10. Backup off-cluster copy and restore rehearsal.

---

## 12. Roadmap

### P0 — Production readiness

- Production OIDC/SSO onboarding with a customer identity provider, plus an external authentication
  review.
- Managed PostgreSQL with PITR and a tested restore; the local WAL/base-backup drill is done.
- Managed Redis HA with authentication and TLS.
- Secret manager integration and rotation; environment-variable sourcing and the `prod` guard are done.
- Public TLS/DNS/ingress plus signature-based WAF/bot protection; the local edge already enforces
  per-IP quotas and size limits.
- Real Alertmanager receiver and escalation policy; runbook links and a local delivery drill are done.
- Staging-sized load, failover, and rollback drills.
- External penetration test and remediation.

### P1 — Product depth

- Attachments with malware scanning and storage abstraction.
- Email ingestion and outbound notifications.
- Kafka consumer with dead-letter handling and idempotent consumers.
- Full-text search (PostgreSQL full-text or OpenSearch).
- Saved views, bulk actions, and richer reporting.
- Custom fields and configurable workflows.
- Audit hash anchoring to external immutable storage.

### P2 — Experience and scale

- Cross-browser and accessibility regression suites.
- Mobile PWA/native shell.
- Internationalisation.
- CMDB relationships and dependency views.
- More granular SLA pause reasons and business calendars.
- Multi-region and read-replica guidance.

### Immediate demo hardening (optional)

- Replace shared demo credentials with per-demo accounts.
- Hide or disable the administrator account on the public demo.
- Add a visitor banner explaining that the data is synthetic.
- Periodically reset demo data from the dump.
- Put a rate limit or access gate in front of the public URL.

---

## 13. Conclusion

OpsPilot is a coherent ITSM product and a serious engineering artifact. Its value is not that it
out-features ServiceNow or Jira Service Management; it is that it combines a realistic service
management domain with tenant isolation, security depth, audit integrity, concurrency correctness,
operability, and honest documentation — and it runs for $0 on a workstation.

For a small team, an MSP, or a platform group that wants a self-hosted ITSM core, OpsPilot is a
credible starting point. For an enterprise that needs a certified, globally supported suite, it is a
reference architecture and a demonstration of how such a system should be built, not a replacement.

The next step is not more demo polish. It is choosing a production target and closing the P0 gaps:
identity, managed data services, secrets, edge protection, alerting, and staging validation.

---

## Appendix A — Representative API surface

Base path: `/api/v1`. Authentication uses `Authorization: Bearer <accessToken>`. The refresh token is
an `HttpOnly` cookie scoped to `/api/v1/auth`.

| Area | Representative endpoints |
| --- | --- |
| Auth | `POST /auth/login`, `POST /auth/refresh`, `POST /auth/logout`, `GET /auth/me` |
| MFA | `POST /auth/mfa/verify`, `POST /auth/mfa/enroll/start`, `POST /auth/mfa/enroll/complete` |
| Tickets | `GET/POST /tickets`, `POST /incidents`, `POST /service-requests`, `GET /tickets/{id}` |
| Ticket actions | `/assignments`, `/comments`, `/transitions`, `/resolve`, `/incidents/{id}/major-incident` |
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

A stale `If-Match` returns `409 Conflict` as `application/problem+json` with `"code": "conflict"`.

---

## Appendix B — Data model tables

`tenant`, `department`, `team`, `team_member`, `app_user`, `role`, `user_role`, `refresh_token`,
`audit_event`, `notification`, `outbox_event`, `idempotency_record`, `business_calendar`, `holiday`,
`sla_policy`, `sla_clock`, `ticket_sequence`, `ticket`, `ticket_comment`, `service_catalog_item`,
`knowledge_article`, `article_revision`, `asset_model`, `asset`, `change_sequence`,
`change_request`, `change_approval`, `scheduler_lease`, `mfa_recovery_code`, `mfa_challenge`.

Every tenant-owned table carries `tenant_id`. `scheduler_lease` is the non-tenant coordination
table.

---

## Appendix C — Glossary

| Term | Meaning |
| --- | --- |
| **ITSM** | IT service management: the processes and tools for delivering IT services |
| **SLA** | Service level agreement: a committed response or resolution target |
| **CAB** | Change advisory board: the group that approves changes |
| **CMDB** | Configuration management database: assets and their relationships |
| **RBAC** | Role-based access control |
| **TOTP** | Time-based one-time password, used for MFA |
| **Outbox** | A table of events written in the same transaction as a business change, then relayed |
| **Idempotency** | Safely repeating a request without applying it twice |
| **Optimistic locking** | Detecting concurrent updates with a version/ETag check |
| **PITR** | Point-in-time recovery for a database |
| **WAF** | Web application firewall |
| **OIDC** | OpenID Connect, an identity federation protocol |
| **SLO** | Service level objective: an internal reliability target |
| **HPA / PDB** | Kubernetes horizontal pod autoscaler / pod disruption budget |

---

## Appendix D — Evidence and useful commands

```powershell
# Local status
kubectl -n opspilot get pods
curl.exe -s http://localhost/actuator/health

# Public status (stable demo)
curl.exe -s https://<machine>.<tailnet>.ts.net/actuator/health

# Backend tests
. .\scripts\env.ps1
mvn -B test

# Browser smoke
cd apps\web
$env:OPSPILOT_BASE_URL='http://localhost'
npx playwright test

# Edge proxy drill (compose stack; generate the local certificate once)
powershell -NoProfile -ExecutionPolicy Bypass -File .\scripts\edge-cert.ps1
docker compose -f platform/docker/compose.yaml --profile edge up -d --build
python scripts\edge-drill.py

# PostgreSQL point-in-time restore drill (disposable stack)
python scripts\pitr-drill.py

# Alert rule validation and delivery drill (disposable Alertmanager + webhook)
python scripts\alert-drill.py

# Start/refresh the stable public demo
powershell -NoProfile -ExecutionPolicy Bypass -File .\scripts\stable-demo.ps1

# Disable the public demo
powershell -NoProfile -ExecutionPolicy Bypass -File .\scripts\stable-demo.ps1 -Disable
```

---

## Appendix E — Repository map

```
pom.xml                        Maven reactor
apps/
  api/                         Spring Boot composition root, Flyway, seed
  web/                         React SPA, Vite, Playwright smoke
modules/
  common/ organization/ identity/ audit/ notification/
  sla/ ticketing/ knowledge/ assets/
docs/
  architecture.md  api.md  runbook.md  rehearsals.md  public-demo.md
  alerting.md  secrets.md
  production-readiness.md  oidc-provider-checklist.md  download.md
  adr/                           Architecture decision records
  evidence/                      Recorded walkthroughs, drills, and test runs
  security/threat-model.md
platform/
  docker/                        Dockerfile + compose
  durability/                    PostgreSQL WAL archive and PITR restore stack
  edge/                          nginx TLS proxy template, limits, and drill notes
  keycloak/                      Local OIDC realm fixture (test only)
  k8s/                           Deployment, Redis, ingress, HPA, PDB, network policy
  observability/                 Prometheus, Alertmanager, Grafana, SLO rules
  loadtest/                      k6 authenticated read-path test
scripts/
  bootstrap-toolchain.ps1  env.ps1  build-all.ps1
  production-preflight.ps1  pin-image.ps1  rollback.ps1
  public-demo.ps1  stable-demo.ps1  package-release.ps1
  edge-cert.ps1  edge-drill.py  pitr-drill.py  alert-drill.py
  break-glass-drill.py  oidc-walkthrough.py  build-report.py
.github/workflows/ci.yml        Build, test, browser smoke, scan, compose and alert drills
```

---

*Report prepared from the repository at commit `cc84a0c`, the project documentation, and the
verified local deployment on 16 December 2026. Code metrics are counts from the current working
tree and will change as the project evolves.*
