# Observability stack

Prometheus, alert rules, and a provisioned Grafana dashboard for OpsPilot.

## Run locally

The API must be running on port 8080 with the `prometheus` actuator endpoint exposed
(the default local profile does this).

```powershell
docker compose -f platform/observability/docker-compose.yml up -d
```

- Prometheus: <http://localhost:9090>
- Grafana: <http://localhost:3000> (default `admin` / `change-me`; override with
  `GRAFANA_ADMIN_USER` and `GRAFANA_ADMIN_PASSWORD`)
- Dashboard: **OpsPilot → OpsPilot Operations**

The scrape target is `host.docker.internal:8080`. On Linux, Docker Compose maps that name
through `extra_hosts: host.docker.internal:host-gateway`. For a remote API, edit
`prometheus.yml` or run Prometheus with your own config.

## Alerts

`alerts.yml` ships with:

| Alert | Condition |
| --- | --- |
| `OpsPilotDown` | scrape target unreachable for 2m |
| `OpsPilotHighErrorRate` | 5xx ratio above 5% for 5m |
| `OpsPilotLatencyHigh` | p95 above 2s for 10m |
| `OpsPilotOutboxBacklog` | more than 100 pending outbox events for 10m |
| `OpsPilotOutboxStalled` | oldest pending event older than 5m |
| `OpsPilotSlaBreaches` | any SLA clock in `breached` for 5m |
| `OpsPilotAuthRateLimited` | sustained auth throttling |
| `OpsPilotRedisRateLimiterDegraded` | Redis limiter fallback observed |
| `OpsPilotHeapPressure` | heap above 90% for 10m |

Prometheus evaluates the rules; connect Alertmanager (not bundled) to route them.

## Production notes

- Scrape the API over the cluster network, not the public ingress.
- Keep `/actuator/prometheus` off the public listener or restrict it with network policy.
- Retain metrics according to incident-review needs; 15 days is configured locally.
- Dashboards are read-only provisioning; change them in Grafana and export, or edit the JSON.
