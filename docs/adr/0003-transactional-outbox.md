# ADR 0003 — Transactional outbox for domain events

- **Status:** Accepted
- **Date:** 2026-12-03
- **Deciders:** OpsPilot engineering

## Context

Business actions must produce audit entries and integration events (ticket assigned, SLA
breached, change approved). Publishing directly to a broker inside a request creates a
dual-write problem: the database commit and the broker publish can diverge. Conversely,
publishing after commit can lose events if the process dies.

A Kafka broker is optional for local development and demo use.

## Decision

Use a **transactional outbox**:

- `outbox_events` rows are written in the same transaction as the business change.
- Each row records event type, aggregate type/id, JSON payload, creation time, and dispatch
  state.
- A scheduled relay drains pending rows in small batches, marks them dispatched, and optionally
  publishes to Kafka when `OPSPILOT_KAFKA_ENABLED=true`.
- Consumers must be idempotent because delivery is at-least-once.

## Consequences

**Positive**
- No lost events on crash: either both the change and the event commit, or neither does.
- Kafka is not required to run or test the application.
- The outbox is a durable integration log that can be replayed.

**Negative**
- Event delivery is eventually consistent, not synchronous.
- The relay is in-process and assumes a single writer today; multiple replicas need leader
  election or a `SELECT … FOR UPDATE SKIP LOCKED` claim strategy.
- Requires housekeeping for dispatched rows.

## Follow-ups

- Add a dead-letter table and retry/backoff metadata.
- Add relay metrics (lag, batch size, failures).
- Add a Kafka consumer example and schema registry decision before enabling in production.
