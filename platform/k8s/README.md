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

## 5. Service monitor (optional)

```bash
kubectl apply -f platform/k8s/servicemonitor.yaml
```

## Production checklist

- [ ] Real secrets from a secret manager, not `secret.example.yaml`
- [ ] TLS terminated at the ingress; `OPSPILOT_COOKIE_SECURE=true`
- [ ] `OPSPILOT_SEED=false` and demo users removed
- [ ] PostgreSQL backups and point-in-time recovery tested
- [ ] Redis persistence/HA (or accept local fallback) decided
- [ ] Prometheus scraping `opspilot-api` and alerts routed to Alertmanager
- [ ] OTLP endpoint configured if tracing is desired
- [ ] Pod security standards restricted; image scanned and pinned by digest
- [ ] Load test executed against a staging copy (`platform/loadtest`)
- [ ] Rollback rehearsed (`kubectl rollout undo deploy/opspilot-api`)
