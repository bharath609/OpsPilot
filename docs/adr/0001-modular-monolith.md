# ADR 0001 — Build a modular monolith, not microservices

- **Status:** Accepted
- **Date:** 2026-12-03
- **Deciders:** OpsPilot engineering

## Context

OpsPilot is an ITSM platform whose first release must demonstrate tenant isolation, ticket
lifecycle correctness, SLA calculation, auditability, and a coherent UI. The team is small and
the deployment target is initially a single environment.

Microservices would introduce network calls, distributed transactions, service discovery,
independent pipelines, and operational overhead before the domain boundaries are proven. The
domain does have clear subdomains (identity, ticketing, SLA, assets, knowledge, audit), which
we want to keep separable.

## Decision

Build a **modular monolith**:

- One Maven reactor and one deployable Spring Boot jar.
- Nine business modules with **published interfaces** (`OrganizationApi`, `IdentityApi`,
  `TicketQueryApi`, `SlaQueryApi`, etc.).
- Modules may not depend on each other's repositories or entities.
- HTTP, security, scheduling, and seeding live in the composition root (`apps/api`).
- Cross-module side effects flow through the transactional outbox.

## Consequences

**Positive**
- Strong boundaries without distributed-systems failure modes.
- Single transaction for ticket + SLA + audit + outbox writes.
- Fast local development, one CI pipeline, one artifact to operate.
- Extraction to services remains possible along published interfaces if a module needs
  independent scaling.

**Negative**
- A module boundary is enforced by discipline and dependency review, not the network.
- The whole application scales together.
- The outbox relay and SLA evaluator require election before horizontal scaling.
