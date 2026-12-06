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

- `OPSPILOT_DB_URL` and `OPSPILOT_DB_USER`
- `OPSPILOT_ALLOWED_ORIGINS` and the ingress host/TLS secret
- the image reference
- the Postgres egress CIDR in the network policy

## 3. Optional in-cluster Redis

```bash
kubectl apply -f platform/k8s/redis.yaml
```

If you use managed Redis instead, remove the Redis manifest and point
`OPSPILOT_REDIS_HOST`/`OPSPILOT_REDIS_PORT` at it. The API falls back to local counters
when Redis is unreachable, but shared limiting requires Redis.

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

## 5. Rollback

```bash
kubectl -n opspilot rollout history deploy/opspilot-api
kubectl -n opspilot rollout undo deploy/opspilot-api
kubectl -n opspilot rollout status deploy/opspilot-api --timeout=5m
```

`scripts/rollback.ps1` runs the same sequence and prints the resulting pods. Rollback does not
reverse Flyway migrations; migrations are forward-only. If a release includes a destructive schema
change, restore from the database backup/PITR point taken before the rollout instead.

## 6. Service monitor (optional)

```bash
kubectl apply -f platform/k8s/servicemonitor.yaml
```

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
- [x] Scheduled retention for refresh tokens, idempotency rows, MFA challenges, and published
      outbox rows
- [x] SLO recording rules and burn-rate alerts in `platform/observability/slo.yml`
- [ ] Real secrets from a secret manager, not `secret.example.yaml`
- [ ] Image digest pinned in the committed manifest (the command/script is provided)
- [ ] PostgreSQL backups and point-in-time recovery tested
- [ ] Redis persistence/HA (or accept the local fallback) decided
- [ ] Prometheus scraping every replica and alerts routed to a real Alertmanager receiver
- [ ] `OTEL_EXPORTER_OTLP_ENDPOINT` pointed at your collector, or removed
- [ ] Load test executed against a staging copy (`platform/loadtest`)
- [ ] Rollback rehearsed in staging with `scripts/rollback.ps1`
