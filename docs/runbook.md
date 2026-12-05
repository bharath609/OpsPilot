# Runbook

Operational notes for running OpsPilot locally and in a single-node deployment. The API exports
Prometheus metrics, health probes, and optional OTLP traces; dashboards and alert rules are
deployment responsibilities.

## Processes

| Process | Purpose |
| --- | --- |
| `opspilot-api` | Spring Boot API + embedded SPA + schedulers (SLA evaluator, outbox relay) |
| PostgreSQL 16 | Persistent store (or H2 file DB in local dev) |
| Kafka (optional) | Outbox event delivery when `OPSPILOT_KAFKA_ENABLED=true` |

## Start / stop (local)

```powershell
# build once (SPA + jar)
.\scripts\build-all.ps1

# start with the portable JDK, not whatever `java` is on PATH
. .\scripts\env.ps1
$java = Join-Path $env:JAVA_HOME 'bin\java.exe'
$p = Start-Process $java -ArgumentList '-jar','apps\api\target\opspilot-api-0.1.0-SNAPSHOT.jar' `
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
| Liveness / readiness | `curl -fsS http://localhost:8080/actuator/health` and `/actuator/health/readiness` |
| Metrics | `curl -fsS http://localhost:8080/actuator/prometheus` |
| API auth | `POST /api/v1/auth/login` with a demo account |
| SPA | `GET /` returns the React shell |
| DB connectivity | Included in the actuator health indicator |
| Outbox backlog | `select count(*) from outbox_event where published_at is null;` |
| Breached clocks | `GET /api/v1/sla/stats` as a report reader |
| Audit chain | Inspect `audit_event` ordering by `occurred_at`; `prev_hash` must equal the prior `hash` |

Useful metric names: `opspilot_outbox_pending`, `opspilot_outbox_oldest_pending_age_seconds`,
`opspilot_sla_clocks{state=...}`, `http_server_requests_seconds`,
`opspilot_auth_rate_limited_total`, and `opspilot_auth_login_failures_total`.

## Common failures

### Application fails to start with a Flyway error
- Confirm the database URL/driver and credentials.
- Never edit an applied migration in place; add `V2__…` instead.
- For a disposable local DB, stop the app and delete `./data/opspilot`, then restart.

### `401` on every request
- Access token expired: the SPA refreshes automatically; API clients must call
  `POST /api/v1/auth/refresh` with the `opspilot_rt` cookie.
- Wrong tenant slug, disabled user, locked account, and bad password all return the same generic
  error by design.
- A reused/revoked refresh token revokes the whole family; log in again.

### `429 Too Many Requests`
- Login/refresh exceeded the per-source limit (`OPSPILOT_LOGIN_RATE_LIMIT`,
  `OPSPILOT_REFRESH_RATE_LIMIT`). Honor `Retry-After` or move the limit to a gateway.
- If a user is locked after failed logins, wait for `OPSPILOT_AUTH_LOCK_DURATION` or reset
  `failed_login_attempts`/`locked_until` for that account during a verified support call.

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
from outbox_event where published_at is null
group by event_type;

-- tenant ticket volume
select tenant_id, status, count(*)
from ticket group by tenant_id, status order by tenant_id, status;

-- breached clocks
select tenant_id, count(*)
from sla_clock where resolution_breached_at is not null
group by tenant_id;

-- locked accounts
select id, tenant_id, email, failed_login_attempts, locked_until
from app_user where locked_until > now();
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
3. Move rate limiting to a gateway or shared store; the built-in limiter is per instance.
4. Add alert rules on outbox lag/age, SLA breach counts, 5xx rate, and auth failures.

## Security incident first steps

1. Rotate `OPSPILOT_JWT_SECRET` (invalidates all access tokens).
2. Revoke refresh tokens for affected users (delete rows or set `revoked_at`).
3. Disable affected accounts (`app_user.status = 'SUSPENDED'`), then investigate audit events.
4. Preserve `audit_event` and application logs; do not rewrite the chain.
5. If audit integrity is in doubt, compare the highest hash with any external anchor.
