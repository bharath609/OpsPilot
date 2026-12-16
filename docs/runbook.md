# Runbook

Operational notes for running OpsPilot locally and in a single-node or Kubernetes deployment. The
API exports Prometheus metrics, health probes, and optional OTLP traces. A Prometheus/Grafana stack
and alert rules are in `platform/observability`; Kubernetes manifests are in `platform/k8s`.

## Processes

| Process | Purpose |
| --- | --- |
| `opspilot-api` | Spring Boot API + embedded SPA + schedulers (SLA evaluator, outbox relay) |
| PostgreSQL 16 | Persistent store (or H2 file DB in local dev) |
| Redis (optional) | Shared authentication rate-limit counters when `OPSPILOT_RATE_LIMIT_STORE=redis` |
| Kafka (optional) | Outbox event delivery when `OPSPILOT_KAFKA_ENABLED=true` |

## Start / stop (local)

```powershell
# build once (SPA + jar)
.\scripts\build-all.ps1

# start with the portable JDK, not whatever `java` is on PATH
. .\scripts\env.ps1
$java = Join-Path $env:JAVA_HOME 'bin\java.exe'
$p = Start-Process $java -ArgumentList '-jar','apps\api\target\opspilot-api-0.1.0.jar' `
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
`opspilot_auth_rate_limited_total`, `opspilot_auth_login_failures_total`, and
`opspilot_auth_rate_limit_redis_failures_total`.

## Edge proxy (local staging)

`platform/edge/default.conf.template` puts nginx in front of the API. Compose runs it as the
`edge` service; the API port is published on `127.0.0.1:8080` for debugging only.

| Item | Value |
| --- | --- |
| HTTPS | `https://localhost:8443` (self-signed) |
| HTTP redirect | `http://localhost:8088` → HTTPS |
| Limits | auth 5 r/s burst 10, API 50 r/s burst 100, 20/50 concurrent connections per IP |
| Size limits | 2 MB body, 8 KB header line, 10 s body/header timeout |
| Rejection codes | `payload_too_large` 413, `rate_limited` 429, `connection_limited` 503, `edge_bad_request` 400 |

```powershell
# One-time certificate (never committed)
powershell -NoProfile -ExecutionPolicy Bypass -File .\scripts\edge-cert.ps1

# Start / stop the whole stack (the edge profile needs the certificate above)
docker compose -f platform/docker/compose.yaml --profile edge up -d --build
docker compose -f platform/docker/compose.yaml --profile edge ps
docker compose -f platform/docker/compose.yaml --profile edge down

# Recorded drill: TLS, redirect, headers, limits, and the normal login flow
python scripts\edge-drill.py
```

The certificate is self-signed. Trust `platform/edge/certs/edge.crt` locally if a browser should
open the edge without a warning; otherwise accept the warning for local testing.

`OPSPILOT_TRUST_FORWARDED_HEADERS=true` is set only in this compose deployment. It makes the
application use `X-Forwarded-For` for rate limiting and audit. Do not enable it when clients can
reach the API directly and spoof that header.

If the edge returns `502`, the API container is not up yet; check
`docker compose -f platform/docker/compose.yaml logs api`. If `https://localhost:8443` refuses the
connection, confirm `platform/edge/certs/edge.crt` and `edge.key` exist and that the `edge` service
is running.

## Common failures

### Application fails to start with a Flyway error
- Confirm the database URL/driver and credentials.
- Never edit an applied migration in place; add `V2__…` instead.
- For a disposable local DB, stop the app and delete `./data/opspilot`, then restart.

### `401` on every request
- Access token expired: the SPA refreshes automatically; API clients must call
  `POST /api/v1/auth/refresh` with the `opspilot_rt` cookie **and** the `opspilot_csrf` cookie plus
  a matching `X-CSRF-Token` header.
- Wrong tenant slug, disabled user, locked account, and bad password all return the same generic
  error by design.
- A reused/revoked refresh token revokes the whole family; log in again.

### `403` on refresh or logout
- The CSRF cookie and header are missing or do not match. Fetch `GET /api/v1/auth/csrf`, or log in
  again if the browser lost the cookie. Refresh rotates the token; read the new cookie afterwards.
- An unexpected `Origin` header also returns `403`.

### `429 Too Many Requests`
- At the edge (detail mentions "The edge rate limit was exceeded"), the per-IP proxy quota was
  exceeded. Honor `Retry-After`; see [Edge proxy (local staging)](#edge-proxy-local-staging).
- Login/refresh/MFA exceeded the per-source limit (`OPSPILOT_LOGIN_RATE_LIMIT`,
  `OPSPILOT_REFRESH_RATE_LIMIT`, `OPSPILOT_MFA_RATE_LIMIT`). Honor `Retry-After` or move the limit
  to a gateway.
- If `OPSPILOT_RATE_LIMIT_STORE=redis`, check Redis reachability and
  `opspilot_auth_rate_limit_redis_failures_total`. During an outage the limiter falls back to
  per-instance counters, which weakens but does not disable protection.
- If a user is locked after failed logins, wait for `OPSPILOT_AUTH_LOCK_DURATION` or reset
  `failed_login_attempts`/`locked_until` for that account during a verified support call.

### `403` on a valid user
- Check the role's permissions in `Permissions.BY_ROLE`.
- `LEAD` is the only non-admin role with `sla:manage`, `audit:read`, `user:read`, and
  `team:manage`.

### `401` after a correct password
- The account may have MFA enabled: the login response returns `mfaRequired` and `mfaToken` instead
  of tokens. Complete `POST /api/v1/auth/mfa/verify` within `OPSPILOT_MFA_CHALLENGE_TTL` (5 minutes
  by default). A challenge is invalidated after five bad codes.
- If the tenant requires MFA and the account has none, the response returns
  `mfaEnrollmentRequired` and `mfaToken` instead. Complete `POST /api/v1/auth/mfa/enroll/start` and
  `POST /api/v1/auth/mfa/enroll/complete` within the same TTL; the user must save the recovery codes
  returned once.
- A user who lost the authenticator can spend a recovery code in the same field. If recovery codes
  are also lost, a tenant administrator can clear the second factor from **Administration → Users**
  (MFA column → Reset), or call
  `POST /api/v1/users/{id}/mfa/reset`. The reset is audited as `user.mfa.reset` and revokes that
  user's refresh tokens. It is the supported break-glass path; direct SQL bypasses the audit trail.
- If `PUT /api/v1/tenant/mfa-policy` returns `400` when enabling, the calling administrator has not
  activated MFA on their own account. Enroll at `/security` first, then retry.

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
- Confirm a healthy replica holds the lease: `opspilot_scheduler_lease_acquired_total{name="outbox-relay"}`
  should keep increasing, while other replicas record `opspilot_scheduler_lease_skipped_total`.
- If Kafka is enabled, verify broker reachability; events remain in the outbox for retry.

## Identity provider outage (break-glass)

When a tenant has disabled local passwords after proving federated sign-in, the provider is the only
way in. If the provider is down, the tenant is locked out by design and must be recovered by an
operator with database access. This path is exercised by `scripts/break-glass-drill.py`; the
recorded run is in [`evidence/ws1-break-glass-drill.md`](evidence/ws1-break-glass-drill.md).

1. **Confirm the outage.** Discovery fails or the provider returns 5xx, and password login for the
   tenant returns `401` because `password_login_enabled` is false.
2. **Record the decision.** Open an incident, name the approver, and note the tenant slug. Re-enabling
   passwords is an availability action with a security trade-off.
3. **Re-enable local passwords for that tenant only.**

   ```sql
   update tenant
      set password_login_enabled = true
    where slug = 'acme';
   ```

   Run it through the database maintenance path used for the environment (for the local fixture,
   `docker exec opspilot-local-db psql -U opspilot -d opspilot -c "..."`). Expect `UPDATE 1`; `0`
   means the slug is wrong.
4. **Sign in and recover.** Use the administrator password, confirm `/auth/me`, and keep the session
   until the provider returns.
5. **Restore the policy.** Once SSO works again, sign in through the provider and set the tenant back
   to `LINK_ONLY` or `AUTO_PROVISION` with `passwordLoginEnabled=false` through
   `PUT /api/v1/tenant/sso-policy`.
6. **Review.** Confirm the later `tenant.sso_policy` and `auth.oidc.login` audit events, and that no
   other tenant changed. The direct database update is not an application audit event, so record it
   in the incident timeline with the operator and approver.

Do not edit `app_user` password hashes during a break-glass recovery; reset the policy and use an
existing credential. There is no supported way to inject a new password without a logged-in
administrator, which is deliberate.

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

-- MFA state (never select mfa_secret unless required for support)
select id, tenant_id, email, mfa_enabled, mfa_enrolled_at
from app_user where mfa_enabled = true;

-- pending MFA challenges and unused recovery codes per user
select user_id, count(*) from mfa_challenge
where consumed_at is null and expires_at > now() group by user_id;
select user_id, count(*) from mfa_recovery_code
where used_at is null group by user_id;
```

Backups (PostgreSQL):

```bash
pg_dump -Fc -d opspilot > opspilot-$(date +%F).dump
pg_restore -d opspilot --clean --if-exists opspilot-YYYY-MM-DD.dump
```

## Scaling checklist

The outbox relay and SLA evaluator are already safe to run on multiple replicas because they
acquire a database lease. Before raising replica counts:

1. Confirm `opspilot_scheduler_lease_acquired_total` increases on exactly one replica per
   scheduler, and that `scheduler_lease` rows are advancing.
2. Set `OPSPILOT_RATE_LIMIT_STORE=redis` and point `OPSPILOT_REDIS_HOST` at shared Redis.
3. Scrape every replica and route the alerts in `platform/observability/alerts.yml` to a real
   Alertmanager receiver.
4. Keep `outbox.lease-ttl` comfortably above the longest relay batch, and `sla.lease-ttl` above
   the longest evaluation run.
5. Load-test against staging with production-sized PostgreSQL before raising replica counts.

## Observability

```powershell
docker compose -f platform/observability/docker-compose.yml up -d
```

Prometheus scrapes `host.docker.internal:8080`, loads `alerts.yml` and `slo.yml`, and forwards
alerts to the bundled Alertmanager on <http://localhost:9093>; Grafana provisions the OpsPilot
dashboard. The default Alertmanager receiver drops notifications until you add a real integration in
`platform/observability/alertmanager.yml`. In Kubernetes, apply
`platform/k8s/servicemonitor.yaml` or scrape the pods directly. Keep `/actuator/prometheus` off
the public ingress.

The rule files, the Alertmanager configuration, and the full Prometheus → Alertmanager → webhook
delivery path were rehearsed locally; see
[`evidence/ws5-alerting.md`](evidence/ws5-alerting.md). Production still needs a real receiver with
credentials and an escalation policy.

## Alert response

Every alert in `alerts.yml` and `slo.yml` carries a `severity` label and a `runbook_url` annotation
that points at the matching subsection below. Severity, ownership, and response targets are defined
in [`alerting.md`](alerting.md).

None of these alerts reach a paging service yet: the bundled Alertmanager uses a drop receiver, so
alerts are visible in the Alertmanager UI (<http://localhost:9093>) only. Add a real receiver before
relying on any alert outside a live session.

### OpsPilotDown

**Critical.** Prometheus has not scraped `/actuator/prometheus` for two minutes.

1. `curl -fsS http://localhost:8080/actuator/health` and the readiness probe; check the container or
   pod status (`docker compose ps`, `kubectl get pods`).
2. If the process is gone, check the last 200 log lines for a Flyway, port, or OOM failure. Restart
   only after the cause is identified; a crash loop hides the first error.
3. If the process is running but unreachable, check the port mapping and the edge proxy upstream.
4. Escalate if the API is not serving within 15 minutes or the database is unavailable.

### OpsPilotHighErrorRate

**Critical.** More than 5% of requests returned 5xx over five minutes.

1. Open the Grafana **OpsPilot Operations** dashboard and find the endpoint with the errors.
2. Check `docker compose logs` for stack traces around the first failure; correlate with the last
   deploy.
3. If a release caused it, roll back with `scripts/rollback.ps1`; do not debug forward during an
   active incident.
4. Capture the failing request IDs and escalate to the service owner.

### OpsPilotLatencyHigh

**Warning.** p95 server latency above two seconds for ten minutes.

1. Compare API latency with database latency and saturation; look for a long ticket search, a
   missing index, or lock contention.
2. Check JVM heap and GC pauses (`OpsPilotHeapPressure` often fires alongside).
3. Confirm the load is expected. If it is not, find the client or query responsible before scaling.
4. Record the finding even if it self-resolves.

### OpsPilotOutboxBacklog

**Warning.** More than 100 outbox events pending for ten minutes.

1. Confirm the relay lease is being acquired: `opspilot_scheduler_lease_acquired_total{name="outbox-relay"}`.
2. Check database latency and the relay log lines for retries or a poison event.
3. If a single event blocks the relay, follow the outbox troubleshooting steps under
   [Outbox not draining](#outbox-not-draining).

### OpsPilotOutboxStalled

**Critical.** The oldest pending event is more than five minutes old.

1. Treat as an event-delivery outage: confirm no replica holds a fresh `outbox-relay` lease.
2. Look for a schema mismatch, a stopped database, or repeated relay exceptions.
3. If the lease is held by a dead replica, wait for expiry; do not delete lease rows by hand while a
   replica is alive.

### OpsPilotSlaBreaches

**Warning.** At least one SLA clock entered `breached` for five minutes.

1. Open the SLA report and identify the tenant, priority, and ticket.
2. Confirm the clock is real (not a seeded demo ticket) and whether the breach was already reported.
3. Notify the tenant owner through the agreed channel; the alert is a signal, not the notification.

### OpsPilotSchedulerInactive

**Critical.** No replica renewed the outbox relay or SLA evaluator lease for 15 minutes.

1. Check that the API is up (`OpsPilotDown` usually fires first).
2. Inspect `scheduler_lease` rows and the renewal logs; a clock skew can also trip this.
3. If only one scheduler is affected, restart the replica that last held the lease after confirming
   no other replica is active.

### OpsPilotAuthRateLimited

**Warning.** Sustained authentication throttling (more than five attempts per second).

1. Check whether a demo visitor, a test loop, or a credential-stuffing attempt is responsible.
2. Review audit entries for repeated failures from one address; block at the edge if abusive.
3. Do not raise the login limit during an attack; the limit is the control.

### OpsPilotRedisRateLimiterDegraded

**Warning.** Redis-backed limiting failed over to local counters.

1. Check Redis availability and `OPSPILOT_REDIS_HOST`; the API keeps serving with per-instance
   counters.
2. Expect looser limits across replicas until Redis recovers; note this in the incident log.
3. Restore Redis and confirm the failure counter stops increasing.

### OpsPilotHeapPressure

**Warning.** JVM heap above 90% for ten minutes.

1. Capture a heap histogram or thread dump before restarting.
2. Correlate with traffic, a large export, or a leak introduced by the last release.
3. Raise the container limit only after confirming the working set, not to mask a leak.

### OpsPilotAvailabilitySloBurn

**Critical.** The 5xx ratio is above 2%, burning the provisional 99.9% monthly budget.

1. Treat as an availability incident even if `OpsPilotHighErrorRate` has not fired yet.
2. Follow the `OpsPilotHighErrorRate` steps; the SLO alert is the earlier signal.
3. Record the affected window for the error-budget review.

### OpsPilotLatencySloBurn

**Warning.** p95 latency is above the provisional 1.5s objective for 30 minutes.

1. Follow the `OpsPilotLatencyHigh` steps.
2. Decide whether the objective or the capacity is wrong; do not silently raise the threshold.

### OpsPilotOutboxSloRisk

**Warning.** More than 50 events pending for 15 minutes, threatening event delivery.

1. Follow the `OpsPilotOutboxBacklog` steps before the backlog reaches the critical threshold.
2. Confirm downstream consumers are healthy; a consumer outage can look like a relay problem.

## Retention

`RetentionCleanupJob` runs hourly under a database lease and deletes rows that only serve replay
protection or diagnostics:

| Data | Default retention | Setting |
| --- | --- | --- |
| Expired/revoked refresh tokens | 30 days after expiry or revocation | `opspilot.retention.refresh-token` |
| Idempotency records | 24 hours | `opspilot.retention.idempotency` |
| Consumed/expired MFA challenges | 1 day past expiry | `opspilot.retention.mfa-challenge` |
| Published outbox events | 30 days after publication | `opspilot.retention.outbox` |

Watch `opspilot_retention_deleted_total{type=...}`. Audit events are intentionally not part of this
job; keep them according to the audit-retention policy and archive them before pruning.

## Kubernetes deployment

See `platform/k8s/README.md`. The short version:

```powershell
.\scripts\production-preflight.ps1
```

```bash
kubectl apply -f platform/k8s/opspilot.yaml
# Apply redis.yaml only if you accept the in-cluster fallback; prefer managed Redis.
kubectl apply -f platform/k8s/redis.yaml
kubectl -n opspilot create secret generic opspilot-secrets \
  --from-literal=OPSPILOT_DB_PASSWORD='...' \
  --from-literal=OPSPILOT_JWT_SECRET="$(openssl rand -base64 48)" \
  --from-literal=OPSPILOT_REDIS_PASSWORD="$(openssl rand -base64 32)"
kubectl apply -f platform/k8s/backup-cronjob.yaml
kubectl -n opspilot rollout status deploy/opspilot-api --timeout=5m
```

The preflight rejects H2, development signing keys, insecure cookies, seed data, localhost origins,
and an invalid pool size. It prints the platform checks that remain (secret manager, TLS/DNS, backup
restore, alert routing, staging load test, rollback rehearsal). An External Secrets template and a
backup CronJob are in `platform/k8s/`. A local kind rehearsal of the rollout, digest pinning,
rollback, and logical restore is recorded in `docs/rehearsals.md`; it does not replace a staging
rehearsal against the real database and ingress.

Flyway runs at startup. The outbox relay and SLA evaluator acquire a database lease, so the
replicas in this manifest do not run duplicate schedulers. Delivery remains at-least-once, and
the HPA still needs a staging load test before its thresholds are trusted.

Back up before the first production release, restore one dump into a disposable database, and keep
the dump copy off-cluster. The included CronJob is a logical safety net; use the provider's
continuous backup/PITR for production recovery objectives.

## Load testing

```powershell
Get-Content -Raw platform\loadtest\read-paths.js | docker run --rm -i `
  -e BASE_URL=http://host.docker.internal:8080 `
  grafana/k6:0.58.0 run -
```

Watch error rate, p95 latency, heap, and outbox lag. Treat the k6 thresholds as a starting point,
not a capacity guarantee. A local 20-VU rehearsal passed all thresholds (p95 31.8 ms, 0% failed);
see `docs/rehearsals.md`. Run the same script against a staging copy before changing replica counts
or HPA thresholds.

## Security incident first steps

1. Rotate `OPSPILOT_JWT_SECRET` (invalidates all access tokens).
2. Revoke refresh tokens for affected users (delete rows or set `revoked_at`).
3. Disable affected accounts (`app_user.status = 'SUSPENDED'`), then investigate audit events.
4. Preserve `audit_event` and application logs; do not rewrite the chain.
5. If audit integrity is in doubt, compare the highest hash with any external anchor.
