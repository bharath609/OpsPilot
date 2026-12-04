# ADR 0002 — Shared schema with mandatory tenant scoping

- **Status:** Accepted
- **Date:** 2026-12-03
- **Deciders:** OpsPilot engineering

## Context

OpsPilot is multi-tenant. The two common isolation models are:

1. **Database/schema per tenant** — strongest isolation, highest operational cost, awkward
   migrations and cross-tenant reporting.
2. **Shared schema with a tenant discriminator** — lower cost, simpler operations, but a single
   missing predicate can leak data.

The expected tenant count is moderate and the product needs fast, uniform migrations and a
single demo database.

## Decision

Use a **shared schema** with a `tenant_id` column on every tenant-owned table.

- The tenant is derived from the verified JWT and stored in `TenantContext`.
- Repositories use tenant-qualified finders (`findByTenantIdAndId`, …); services require a
  tenant from context before querying.
- Request bodies cannot select a tenant.
- Cross-tenant reads return **404**, not 403, to avoid leaking existence.
- Unique constraints are tenant-scoped, e.g. `(tenant_id, ticket_number)`,
  `(tenant_id, email)`, `(tenant_id, tag)`.
- Tests cover cross-tenant ticket reads in both directions.

## Consequences

**Positive**
- One migration path and one connection pool.
- Cheap tenant onboarding and straightforward demo seeding.
- Cross-tenant operational reporting is simple.

**Negative**
- Isolation depends on every query being scoped correctly; code review and integration tests
  are critical.
- A noisy tenant can affect others; per-tenant rate limits and resource governance are future
  work.
- Stronger isolation would require a move to schema- or database-per-tenant for regulated
  customers.

## Enforcement

- No controller accepts a tenant id.
- Service methods call `TenantContext.require()`.
- Integration tests assert 404 for cross-tenant ids.
- A future defence-in-depth step is a Hibernate filter or RLS policy in PostgreSQL.
