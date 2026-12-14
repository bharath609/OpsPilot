# Architecture

OpsPilot is a **modular monolith** deployed as a single Spring Boot artifact with an embedded
React SPA. The goal is a coherent ITSM domain with strong module boundaries, not a distributed
system. Modules can later be extracted along their published interfaces if scale demands it.

## System context

```
┌──────────────┐        HTTPS / JSON         ┌──────────────────────────────────────────┐
│  React SPA   │ ──────────────────────────▶ │  Spring Boot API (:8080)                 │
│  (browser)   │ ◀────────────────────────── │  security · controllers · OpenAPI        │
└──────────────┘   Bearer JWT + rt cookie    │                                          │
                                             │  ┌──────────────┐  ┌──────────────────┐  │
                                             │  │ business     │  │ cross-cutting    │  │
                                             │  │ modules      │  │ audit/outbox/    │  │
                                             │  │              │  │ notifications    │  │
                                             │  └──────┬───────┘  └────────┬─────────┘  │
                                             └─────────┼───────────────────┼────────────┘
                                                       │                   │
                                                ┌──────▼───────────────────▼──────┐
                                                │ PostgreSQL 16 / H2 (dev)        │
                                                │ Flyway-managed schema           │
                                                └─────────────────────────────────┘
```

Optional: when `OPSPILOT_KAFKA_ENABLED=true`, the outbox relay publishes stored events to
Kafka. No Kafka consumer ships with this repository.

## Module map

| Module | Owns | Published interface |
| --- | --- | --- |
| `common` | tenant/current-user context, RFC 9457 errors, cursor pagination, clock, outbox entity + relay contract | shared types only |
| `organization` | tenants, teams, team membership | `OrganizationApi` |
| `identity` | users, roles, permissions, password hashing, auth, refresh tokens | `IdentityApi`, `AuthService`, `Permissions`, `TokenIssuer` |
| `audit` | append-only, hash-chained audit events | `AuditService` (record), `AuditQueryApi` |
| `notification` | per-user notification inbox | `NotificationService` |
| `sla` | policies, business calendars, ticket clocks, evaluation | `SlaService`, `SlaQueryApi` |
| `ticketing` | tickets, lifecycle, comments, catalogue, ticket stats | `TicketService`, `TicketQueryApi`, `TicketingDtos` |
| `knowledge` | articles, revisions, publishing | `KnowledgeService`, `KnowledgeDtos` |
| `assets` | assets, models, change requests, CAB approvals | `AssetService`, `AssetDtos` |
| `apps/api` | composition root: controllers, filters, security, seed, SPA fallback | — |

Rules:

1. A module only depends on another module's **published interface** (Java interface or DTO
   record), never on its repositories or entities.
2. Cross-module side effects go through the **transactional outbox**, not direct calls, unless
   the call is a synchronous query needed to serve a request.
3. The composition root owns HTTP concerns. Business modules do not import Spring MVC types
   beyond validation annotations.

## Request lifecycle

1. `CorrelationIdFilter` assigns/propagates a correlation id into MDC and the response.
2. `LoginRateLimitFilter` rejects excess login/refresh attempts before credential work begins.
3. `JwtAuthenticationFilter` validates the bearer token, then binds `TenantContext` and
   `CurrentUserContext`; both are cleared in a `finally` block.
4. The controller delegates to a module service. Services re-check permissions; tenant ids are
   always required from context.
5. The service mutates aggregates in a transaction, records an audit event, and writes outbox
   rows in the same transaction.
6. The controller maps the result to a DTO and, for versioned resources, sets `ETag`.
7. Exceptions are translated by `ProblemDetailsAdvice` into `application/problem+json` with
   `type`, `title`, `status`, `detail`, `code`, and `correlationId`.

## Data model (principal tables)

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

Every tenant-owned table carries `tenant_id`. Unique constraints are tenant-scoped (for
example `(tenant_id, ticket_number)`, `(tenant_id, email)`, `(tenant_id, tag)`). Migrations are
in `apps/api/src/main/resources/db/migration`; `scheduler_lease` (V3) is the non-tenant
coordination table used by background schedulers.

## Ticketing lifecycle

```
NEW ──▶ TRIAGED ──▶ ASSIGNED ──▶ IN_PROGRESS ──▶ RESOLVED ──▶ CLOSED
  │         │            │             │  ▲
  │         └────────────┴─────────────┘  │
  │                                       │
  ├──▶ PENDING_REQUESTER ─────────────────┘
  └──▶ PENDING_VENDOR ────────────────────┘
```

Allowed transitions are validated in the service, not only in the UI. `nextStates` is returned
on ticket detail so the SPA renders only legal actions; `ASSIGNED` and `IN_PROGRESS` are withheld
until the ticket has an assignee. Priority is **derived** from the
impact × urgency matrix; callers cannot set it directly. Resolution records `resolvedAt` and
stops the SLA clock.

## SLA calculation

- A policy is selected by tenant, ticket kind (or `ANY`), and derived priority; the first
  active match wins.
- A clock is created when the ticket is created, with `responseDueAt` and `resolutionDueAt`
  computed from the policy target and the business calendar.
- `BusinessCalendarCalculator` walks working days in the calendar timezone, skipping weekends
  and outside-hours time. Due timestamps are stored as instants (UTC).
- `AT_RISK` is derived when the remaining business minutes fall below a threshold; `BREACHED`
  when a due timestamp passes without the corresponding event. First agent response stamps
  `firstResponseAt`; resolution stamps the resolution outcome.
- `PENDING_REQUESTER` and `PENDING_VENDOR` pause the remaining time; resuming continues from
  the paused business-time balance.
- A scheduled evaluator refreshes clock states and emits notifications/outbox events.

## Consistency and events

- **Transactions:** each command runs in a single database transaction. Optimistic locking via
  JPA `@Version` protects concurrent ticket mutations (`409` on stale `If-Match`).
- **Audit:** an audit row is written in the same transaction as the business change and linked
  to the tenant's previous hash. Tampering with or deleting a row breaks the chain.
- **Outbox:** business events (`ticket.assigned`, `ticket.status-changed`, `sla.breached`,
  `change.approved`, …) are rows in `outbox_event` committed atomically with the change. A
  scheduled relay marks them published and optionally publishes to Kafka. This avoids the
  dual-write problem without requiring a broker for local runs.
- **Idempotency:** unsafe HTTP requests may carry an idempotency key; the composition root
  records the key and replays the stored outcome instead of re-applying the command.

## Security boundaries

- Tenant and principal are bound from the verified JWT per request; request bodies cannot
  choose a tenant.
- Refresh cookies are scoped to `/api/v1/auth`, `HttpOnly`, `SameSite=Strict`, and `Secure`
  when configured.
- CORS is restricted to configured origins, with credentials allowed for the refresh flow.
  Refresh/logout cross-check the `Origin` header and require a double-submit CSRF token.
- Failed logins are counted and temporarily lock the account; login/refresh are rate limited per
  client source. The limiter uses Redis counters when configured so replicas share one budget.
- Actuator exposes health probes, `info`, and Prometheus metrics only; stack traces and exception
  messages are not returned to clients. CSP, HSTS, frame denial, referrer, and permissions
  headers are set by the API.
- The SPA hides actions the user cannot perform, but the API is the enforcement point.

## Observability

- Actuator exposes `/actuator/health/liveness`, `/actuator/health/readiness`, and
  `/actuator/prometheus`. The Prometheus endpoint includes HTTP/JVM metrics plus
  `opspilot_outbox_pending`, `opspilot_outbox_oldest_pending_age_seconds`, and
  `opspilot_sla_clocks{state=...}`.
- The `json` profile switches console logging to ECS JSON; the default profile keeps readable
  logs. The `tracing` profile exports OTLP traces to `OTEL_EXPORTER_OTLP_ENDPOINT`.
- Request logs carry the correlation id returned by the API and injected by `CorrelationIdFilter`.
- `platform/observability` provides a Prometheus scrape config, alert rules, and a provisioned
  Grafana dashboard; `platform/k8s/servicemonitor.yaml` integrates with the Prometheus Operator.

## Deployment

- **Single artifact:** the SPA is copied into `apps/api/src/main/resources/static` and served
  by Spring Boot; unknown non-API routes fall forward to `index.html`.
- **Dev:** Vite serves the SPA on `:5173` and proxies `/api` to `:8080`.
- **Containers:** `platform/docker/compose.yaml` runs PostgreSQL 16 plus the API; Flyway
  migrates on startup and the seeder runs once. The optional `edge` profile adds nginx 1.30 on
  `https://localhost:8443` with TLS, per-IP request/connection quotas, a 2 MB body limit, and
  problem+json rejections (`platform/edge`).

## Scaling notes

- Background schedulers coordinate through a database lease (`scheduler_lease`). Only the owner
  of a non-expired `outbox-relay` or `sla-evaluator` lease runs that job; each tick renews the
  lease, and another replica takes over after the TTL if the owner dies.
- Outbox delivery remains at-least-once. Consumers must be idempotent because a failover can
  replay a batch that was published but not yet marked.
- Sessions are stateless (JWT), so read replicas can be added for query endpoints.
- Hot-path indexes cover `(tenant_id, status)`, `(tenant_id, assignee_id)`,
  `(tenant_id, occurred_at)`, and `(tenant_id, resolution_due_at)`.
