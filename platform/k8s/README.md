# Kubernetes deployment

These manifests are a production-shaped starting point, not a turnkey platform. They assume:

- A PostgreSQL 16 database reachable from the cluster (managed service recommended).
- An ingress controller (the example uses nginx) and a TLS secret.
- A container image pushed to your registry.
- A Prometheus Operator or the compose-based stack in `platform/observability`.

## 1. Build and push the image

```bash
docker build -f platform/docker/Dockerfile -t ghcr.io/your-org/opspilot-api:0.1.0 .
docker push ghcr.io/your-org/opspilot-api:0.1.0
```

Resolve and deploy an immutable digest rather than the mutable tag:

```bash
docker buildx imagetools inspect ghcr.io/your-org/opspilot-api:0.1.0
kubectl -n opspilot set image deploy/opspilot-api \
  api=ghcr.io/your-org/opspilot-api@sha256:<digest>
```

On Windows, `scripts/pin-image.ps1 -Image ghcr.io/your-org/opspilot-api:0.1.0` does the
same and waits for the rollout. Put the pinned reference back into the manifest so the next
`kubectl apply` keeps it.

## 2. Create the namespace and database secret

```bash
kubectl apply -f platform/k8s/opspilot.yaml
kubectl -n opspilot create secret generic opspilot-secrets \
  --from-literal=OPSPILOT_DB_PASSWORD='...' \
  --from-literal=OPSPILOT_JWT_SECRET="$(openssl rand -base64 48)" \
  --from-literal=OPSPILOT_REDIS_PASSWORD="$(openssl rand -base64 32)"
```

Edit `platform/k8s/opspilot.yaml` first:

- `OPSPILOT_DB_URL`, `OPSPILOT_DB_HOST`, `OPSPILOT_DB_PORT`, `OPSPILOT_DB_NAME`, and
  `OPSPILOT_DB_USER`
- `OPSPILOT_ALLOWED_ORIGINS` and the ingress host/TLS secret
- the image reference
- the Postgres egress CIDR in the network policy
- `OPSPILOT_DB_POOL_SIZE` (default 10 per replica) against the database connection limit

### Secret manager

`secret.example.yaml` and the `kubectl create secret` command are local patterns. For production,
use your platform secret manager. `external-secrets.example.yaml` is a template for External
Secrets Operator with AWS Secrets Manager; replace the provider, region, IAM role, and remote key.
The resulting Kubernetes secret must still be named `opspilot-secrets` and contain
`OPSPILOT_DB_PASSWORD`, `OPSPILOT_REDIS_PASSWORD`, and `OPSPILOT_JWT_SECRET`.

### Preflight

Run the preflight check in the shell that holds the deployment environment:

```powershell
.\scripts\production-preflight.ps1
```

It rejects H2, development JWT secrets, insecure cookies, seed data, localhost origins, and an
invalid pool size, then prints the remaining platform checks. It does not contact the cluster,
database, or Redis.

## 3. Redis decision

`redis.yaml` is an optional single-replica, non-persistent Redis for the shared auth limiter. It is
adequate for a small deployment that accepts losing counters on restart; the API falls back to
per-instance counters when Redis is unreachable. For multi-replica production, prefer a managed
Redis service with authentication, TLS where available, and a backup/HA policy. In that case do not
apply `redis.yaml`; point `OPSPILOT_REDIS_HOST`/`OPSPILOT_REDIS_PORT` at the managed endpoint and
put the password in `opspilot-secrets` as `OPSPILOT_REDIS_PASSWORD`.

## 4. Roll out

```bash
kubectl -n opspilot rollout status deploy/opspilot-api --timeout=5m
kubectl -n opspilot port-forward svc/opspilot-api 8080:80
curl -fsS http://localhost:8080/actuator/health/readiness
```

Flyway runs at startup. PostgreSQL advisory locking serialises concurrent migrations, but
during the first rollout with multiple replicas, start one replica first if your database
provider serialises DDL poorly.

The outbox relay and SLA evaluator acquire a database lease (`scheduler_lease`), so the two
replicas do not run duplicate schedulers. Watch
`opspilot_scheduler_lease_acquired_total{name="outbox-relay"}` and
`...{name="sla-evaluator"}`; exactly one replica should be acquiring each lease at a time.

## 5. Backups

`backup-cronjob.yaml` creates a daily logical dump at 02:00 UTC into a 20Gi `ReadWriteOnce`
volume and keeps seven days. Apply it after the namespace and database secret:

```bash
kubectl apply -f platform/k8s/backup-cronjob.yaml
kubectl -n opspilot get cronjob opspilot-postgres-backup
kubectl -n opspilot create job --from=cronjob/opspilot-postgres-backup opspilot-backup-manual
kubectl -n opspilot logs job/opspilot-backup-manual
```

This is not point-in-time recovery. For production, use the database provider's continuous
backup/PITR, copy these dumps off-cluster (object storage or a backup appliance), and rehearse a
restore into a disposable database. To inspect or copy a dump, exec into the CronJob pod or mount
the claim in a temporary pod:

```bash
kubectl -n opspilot run backup-shell --rm -it --image=postgres:16-alpine --restart=Never \
  --overrides='{"spec":{"containers":[{"name":"backup-shell","image":"postgres:16-alpine","command":["sh"],"stdin":true,"tty":true,"volumeMounts":[{"name":"backups","mountPath":"/backups"}]}],"volumes":[{"name":"backups","persistentVolumeClaim":{"claimName":"opspilot-backups"}}]}}'
```

Restore only after taking a fresh backup of the target database:

```bash
pg_restore --clean --if-exists --no-owner --no-privileges \
  -h "$PGHOST" -U "$PGUSER" -d "$PGDATABASE" opspilot-YYYYMMDDTHHMMSSZ.dump
```

## 6. Rollback

```bash
kubectl -n opspilot rollout history deploy/opspilot-api
kubectl -n opspilot rollout undo deploy/opspilot-api
kubectl -n opspilot rollout status deploy/opspilot-api --timeout=5m
```

`scripts/rollback.ps1` runs the same sequence and prints the resulting pods. Rollback does not
reverse Flyway migrations; migrations are forward-only. If a release includes a destructive schema
change, restore from the database backup/PITR point taken before the rollout instead.

## 7. Service monitor (optional)

```bash
kubectl apply -f platform/k8s/servicemonitor.yaml
```

The ServiceMonitor selects every API pod behind the service, so Prometheus scrapes all replicas.
Install it only when the Prometheus Operator CRDs exist. Alert routing is separate: replace the
default drop receiver in `platform/observability/alertmanager.yml` with a real Slack, PagerDuty,
webhook, or email receiver, or point the cluster Alertmanager at the same rules.

## 8. Tracing decision

The `prod` ConfigMap does not set `OTEL_EXPORTER_OTLP_ENDPOINT`. Tracing is opt-in: add the
`tracing` profile and a collector endpoint only when the collector backend is deployed and
retained. Leaving the variable out avoids exporting to a collector that does not exist.

## Local Docker Desktop Kubernetes (local-only)

You can run the production-shaped workload on a workstation's Docker Desktop Kubernetes without
cloud credentials. This is a real Kubernetes deployment, but it is not internet-facing and does not
replace the production checklist below.

1. Enable Kubernetes in Docker Desktop (**Settings → Kubernetes**) and wait for the `docker-desktop`
   context.
2. Build the image into the Docker Desktop image store:

   ```bash
   docker build -f platform/docker/Dockerfile -t localhost:5001/opspilot-api:dev .
   ```

3. Start a disposable PostgreSQL 16 reachable at `host.docker.internal:55433`:

   ```bash
   docker run -d --name opspilot-local-db \
     -e POSTGRES_DB=opspilot -e POSTGRES_USER=opspilot \
     -e POSTGRES_PASSWORD='<local-password>' \
     -p 55433:5432 postgres:16-alpine
   ```

4. Create the namespace and secret, then apply the overlay and Redis:

   ```bash
   kubectl create namespace opspilot
   kubectl -n opspilot create secret generic opspilot-secrets \
     --from-literal=OPSPILOT_DB_PASSWORD='<local-password>' \
     --from-literal=OPSPILOT_REDIS_PASSWORD='<local-redis-password>' \
     --from-literal=OPSPILOT_JWT_SECRET='<at-least-32-random-bytes>'
   kubectl apply -f platform/k8s/docker-desktop.yaml
   kubectl apply -f platform/k8s/redis.yaml
   kubectl -n opspilot rollout status deploy/opspilot-api
   ```

5. Open `http://localhost`. Docker Desktop maps the `LoadBalancer` service to the host.

`platform/k8s/docker-desktop.yaml` runs the `postgres,json` profiles rather than `prod`: it serves
plain HTTP on localhost and enables demo seeding. The image reference `localhost:5001/...` is a
Docker Desktop containerd shortcut, not a remote registry. Use `platform/k8s/opspilot.yaml` with the
real configuration described above for anything beyond a local workstation.

To share this deployment with a phone or another network at zero cost, run
`scripts/stable-demo.ps1`. It enables a free Tailscale Funnel with a stable
`https://<machine>.<tailnet>.ts.net` hostname and adds the origin to
`OPSPILOT_ALLOWED_ORIGINS`. `scripts/public-demo.ps1` is the disposable Cloudflare quick-tunnel
fallback. See [docs/public-demo.md](../../docs/public-demo.md) for the caveats; these are demo
paths, not a production ingress.

## Production checklist

Checked items are provided by the manifests in this directory. Unchecked items need platform or
product action; do not treat the manifests as a turnkey production deployment.

- [x] TLS terminated at the ingress; `OPSPILOT_COOKIE_SECURE=true`
- [x] `OPSPILOT_SEED=false` in the production ConfigMap
- [x] `prod` profile refuses a development JWT secret, seed data, localhost origins, and H2
- [x] Pod security restricted: non-root, read-only root filesystem, dropped capabilities,
      `RuntimeDefault` seccomp
- [x] Image built and scanned in CI (Trivy, HIGH/CRITICAL)
- [x] Scheduler lease prevents duplicate outbox relay and SLA evaluator across replicas
- [x] Optional TOTP MFA for local accounts, with hashed single-use recovery codes
- [x] Tenant-wide MFA policy with forced enrollment and audited administrator reset
- [x] Scheduled retention for refresh tokens, idempotency rows, MFA challenges, and published
      outbox rows
- [x] SLO recording rules and burn-rate alerts in `platform/observability/slo.yml`
- [x] Hikari pool sizing per replica via `OPSPILOT_DB_POOL_SIZE`
- [x] OpenAPI/Swagger disabled by default in the `prod` profile
- [x] ServiceMonitor selects every API replica for Prometheus
- [x] Redis HA decision documented: managed Redis recommended, in-cluster fallback accepted
- [x] Unused OTLP endpoint removed from the default ConfigMap; tracing remains opt-in
- [x] Daily logical backup CronJob and off-cluster copy/restore instructions
- [ ] Real secrets from a secret manager, not `secret.example.yaml`
      (`external-secrets.example.yaml` is a template)
- [ ] Image digest pinned in the committed manifest (the command/script is provided; digest pinning
      and rollback were rehearsed on a local kind cluster, see `docs/rehearsals.md`)
- [ ] PostgreSQL backup restored and point-in-time recovery tested against managed PostgreSQL (a
      local WAL-archive/base-backup drill restored a deleted row; provider PITR and an off-host
      archive remain untested)
- [ ] Alerts routed to a real Alertmanager receiver (Prometheus → Alertmanager → local webhook was
      rehearsed; production credentials and escalation policy are still required)
- [ ] Load test executed against a staging copy (`platform/loadtest`; a local 20-VU read-path
      rehearsal passed, but it is not a capacity certification)
- [ ] Rollback rehearsed in staging with `scripts/rollback.ps1` (rehearsed on local kind only)
