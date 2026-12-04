# Runbook

Operational notes for running OpsPilot locally and in a single-node deployment. This is a
reference runbook for the portfolio build; production would add metrics, tracing, and on-call
dashboards.

## Processes

| Process | Purpose |
| --- | --- |
| `opspilot-api` | Spring Boot API + embedded SPA + schedulers (SLA evaluator, outbox relay) |
| PostgreSQL 16 | Persistent store (or H2 file DB in local dev) |
| Kafka (optional) | Outbox event delivery when `OPSPILOT_KAFKA_ENABLED=true` |

## Start / stop (local)

```powershell
# start
. .\scripts\env.ps1
$p = Start-Process java -ArgumentList '-jar','apps\api\target\opspilot-api-0.1.0-SNAPSHOT.jar' `
  -RedirectStandardOutput '.\logs\api.out.log' -RedirectStandardError '.\logs\api.err.log' `
  -PassThru -WindowStyle Hidden
$p.Id | Set-Content '.\logs\api.pid'

# stop
Stop-Process -Id (Get-Content '.\logs\api.pid') -Force
```

Readiness: `GET http://localhost:8080/actuator/health` returns `{"status":"UP"}`.

## Health checks

| Check | Command |
| --- | --- |
| Liveness / readiness | `curl -fsS http://localhost:8080/actuator/health` |
| API auth | `POST /api/v1/auth/login` with a demo account |
| SPA | `GET /` returns the React shell |
| DB connectivity | Included in the actuator health indicator |
| Outbox backlog | `select count(*) from outbox_events where dispatched_at is null;` |
| Breached clocks | `GET /api/v1/sla/stats` as a report reader |
| Audit chain | Inspect `audit_events` ordering by `occurred_at`; `prev_hash` must equal the prior `hash` |

## Common failures

### Application fails to start with a Flyway error
- Confirm the database URL/driver and credentials.
- Never edit an applied migration in place; add `V2__…` instead.
- For a disposable local DB, stop the app and delete `./data/opspilot`, then restart.

### `401` on every request
- Access token expired: the SPA refreshes automatically; API clients must call
  `POST /api/v1/auth/refresh` with the `opspilot_rt` cookie.
- Wrong tenant slug or disabled user returns the same generic error by design.

### `403` on a valid user
- Check the role's permissions in `Permissions.BY_ROLE`.
- `LEAD` is the only non-admin role with `sla:manage`, `audit:read`, `user:read`, and
  `team:manage`.

### `409 Conflict` on ticket updates
- The client sent a stale `If-Match`. Re-read the ticket (`GET /tickets/{id}`) and retry with the
  new `ETag`.
- This is expected when two agents edit the same ticket.

### SLA clocks look wrong
- Verify the tenant's calendar timezone, workdays, and hours.
- Remember clocks pause in `PENDING_REQUESTER`/`PENDING_VENDOR`.
- The evaluator runs on a schedule; `GET /tickets/{id}/sla` computes the current view.

### Outbox not draining
- Check `logging.level.com.opspilot` for relay errors.
- Confirm only one writer/replica is running (the relay is single-writer today).
- If Kafka is enabled, verify broker reachability; events remain in the outbox for retry.

## Database tasks

```sql
-- pending events
select event_type, count(*)
from outbox_events where dispatched_at is null
group by event_type;

-- tenant ticket volume
select tenant_id, status, count(*)
from tickets group by tenant_id, status order by tenant_id, status;

-- breached clocks
select tenant_id, count(*)
from sla_clocks where resolution_breached_at is not null
group by tenant_id;
```

Backups (PostgreSQL):

```bash
pg_dump -Fc -d opspilot > opspilot-$(date +%F).dump
pg_restore -d opspilot --clean --if-exists opspilot-YYYY-MM-DD.dump
```

## Scaling checklist

Before running more than one API replica:

1. Elect a single outbox relay, or switch to `FOR UPDATE SKIP LOCKED` claiming.
2. Elect a single SLA evaluator, or shard tenants across evaluators.
3. Move rate limiting to the gateway.
4. Add metrics/tracing and alerting on relay lag and SLA breaches.

## Security incident first steps

1. Rotate `OPSPILOT_JWT_SECRET` (invalidates all access tokens).
2. Revoke refresh tokens for affected users (delete rows or set `revoked_at`).
3. Disable affected accounts (`users.status = 'SUSPENDED'`), then investigate audit events.
4. Preserve `audit_events` and application logs; do not rewrite the chain.
5. If audit integrity is in doubt, compare the highest hash with any external anchor.
