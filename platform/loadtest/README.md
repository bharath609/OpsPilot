# Load tests

The k6 script exercises authenticated read paths: dashboard, ticket list, and SLA report.
It logs in once in `setup()` so the login rate limiter does not distort the read test.

## Run with Docker

```powershell
# API must be running locally on :8080
Get-Content -Raw platform\loadtest\read-paths.js | docker run --rm -i `
  -e BASE_URL=http://host.docker.internal:8080 `
  -e OPSPILOT_TENANT=acme `
  -e OPSPILOT_EMAIL=agent@acme.test `
  -e OPSPILOT_PASSWORD=Passw0rd! `
  grafana/k6:0.58.0 run -
```

On Bash, the equivalent is:

```bash
docker run --rm -i \
  -e BASE_URL=http://host.docker.internal:8080 \
  -e OPSPILOT_TENANT=acme \
  -e OPSPILOT_EMAIL=agent@acme.test \
  -e OPSPILOT_PASSWORD='Passw0rd!' \
  grafana/k6:0.58.0 run - < platform/loadtest/read-paths.js
```

On Linux, use `--add-host=host.docker.internal:host-gateway` or set
`BASE_URL=http://172.17.0.1:8080`.

## Local baseline

A 3-minute run on 2026-12-05 against the packaged jar with the local H2 file database
(20 VUs, read paths only) produced:

| Metric | Result |
| --- | --- |
| Checks | 100% (8,836/8,836) |
| HTTP failures | 0% |
| p95 latency | 21.67 ms |
| Iterations | 2,945 |

This validates the script and the local read path. It is **not** a capacity result: H2,
a single node, and demo-sized data are not representative of production PostgreSQL.

## What to watch

- k6 thresholds: error rate below 1%, p95 below 500 ms.
- Prometheus: `http_server_requests_seconds`, `opspilot_outbox_pending`,
  `jvm_memory_used_bytes`, process CPU.
- API logs for `Conflicts`, pool exhaustion, or `Outbox` warnings.

## Before production

1. Run against a staging copy with production-sized PostgreSQL and realistic data.
2. Raise `OPSPILOT_DB_POOL_SIZE` only after checking PostgreSQL connection limits.
3. Test a rolling deploy and a replica loss while the load test runs.
4. Record the saturation point and set HPA/alert thresholds from the observed curve.
