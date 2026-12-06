# ADR 0007 — Database lease for background schedulers

- **Status:** Accepted
- **Date:** 2026-12-05
- **Deciders:** OpsPilot engineering

## Context

The Kubernetes manifest runs two API replicas by default. The outbox relay and SLA evaluator
were plain `@Scheduled` methods, so every replica ran them. That meant duplicate broker
publishes, duplicate SLA breach notifications, and unnecessary database work. The application
already has a shared PostgreSQL database, and local development uses H2 in PostgreSQL mode.

## Decision

Add a small `scheduler_lease` table and a `SchedulerLeaseService`:

- Each API process gets a random owner id at startup.
- Before running, a scheduler calls `tryAcquire(name, ttl)`. A single conditional `UPDATE`
  takes the lease when it is expired or already owned by this process, and returns zero rows
  when another live owner holds it.
- The update runs in its own transaction (`REQUIRES_NEW`) so the lease commits before the
  expensive work starts. A successful tick renews the lease.
- The lease expires after a configurable TTL if the owner crashes. Another replica can then take
  over on its next tick.
- `outbox-relay` and `sla-evaluator` rows are seeded by Flyway. Acquisitions and skips are
  exported as `opspilot_scheduler_lease_acquired_total` and
  `opspilot_scheduler_lease_skipped_total`, tagged by lease name.

TTLs default to 30 seconds for the outbox relay and 5 minutes for the SLA evaluator. They are
configurable with `opspilot.outbox.lease-ttl` and `opspilot.sla.lease-ttl`.

## Alternatives considered

- **ShedLock:** mature, but adds another dependency and table convention for two schedulers.
- **PostgreSQL advisory locks:** simple on PostgreSQL, but the tests and local profile also run
  H2, and an advisory lock is connection-scoped rather than lease-based.
- **`SELECT … FOR UPDATE SKIP LOCKED`:** a good fit for claiming outbox rows, but it does not
  coordinate the SLA evaluator and would require a separate claim protocol.
- **Kubernetes leader election:** couples local runs to Kubernetes and needs RBAC and a lease
  object; the database lease works identically in compose, local H2, and Kubernetes.

## Consequences

**Positive**

- Replicas can scale without duplicate schedulers or duplicate SLA notifications.
- Failover is automatic after the TTL; no manual leader step is required.
- The lease is observable and testable without a cluster.

**Negative / trade-offs**

- Outbox delivery is still at-least-once. A replica that published a batch but died before
  marking it can cause a replay after the lease expires; consumers must be idempotent.
- Lease correctness depends on roughly synchronized database and application clocks. The
  conditional update uses the database for the decision, so only the expiry timestamp is
  application-supplied.
- A long-running batch that exceeds its TTL could overlap with a new owner. TTLs must stay above
  the worst-case batch duration, and batches must remain bounded.
- The scheduler is only as available as the database. If the database is unavailable, neither
  the API nor the schedulers can make progress.
