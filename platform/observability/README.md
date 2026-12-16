# Observability stack

Prometheus, alert rules, and a provisioned Grafana dashboard for OpsPilot.

## Run locally

The API must be running on port 8080 with the `prometheus` actuator endpoint exposed
(the default local profile does this).

```powershell
docker compose -f platform/observability/docker-compose.yml up -d
```

- Prometheus: <http://localhost:9090>
- Alertmanager: <http://localhost:9093>
- Grafana: <http://localhost:3000> (default `admin` / `change-me`; override credentials with
  `GRAFANA_ADMIN_USER` and `GRAFANA_ADMIN_PASSWORD`, or the host port with `GRAFANA_PORT` if
  3000 is already in use)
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
| `OpsPilotSchedulerInactive` | no replica has acquired a scheduler lease for 15m |
| `OpsPilotAuthRateLimited` | sustained auth throttling |
| `OpsPilotRedisRateLimiterDegraded` | Redis limiter fallback observed |
| `OpsPilotHeapPressure` | heap above 90% for 10m |

Prometheus evaluates the rules and forwards them to the bundled Alertmanager. The default
receiver in `alertmanager.yml` drops notifications; add a Slack, PagerDuty, webhook, or email
receiver before relying on it. In Kubernetes, point Prometheus at your cluster Alertmanager or
use the Prometheus Operator's `Alertmanager` resource instead.

Every alert carries a `severity` label and a `runbook_url` annotation that resolves to a subsection
of the [runbook](../../docs/runbook.md#alert-response). Severity, ownership, escalation, and response
targets are defined in [alerting.md](../../docs/alerting.md).

Validate the rules and rehearse delivery locally:

```powershell
python scripts\alert-drill.py
```

The drill runs `promtool` and `amtool`, checks every alert's severity and runbook anchor, and posts a
synthetic alert through the Alertmanager API to a disposable webhook receiver, including the resolved
notification. The recorded run is in
[`docs/evidence/ws5-alerting.md`](../../docs/evidence/ws5-alerting.md). It proves the wiring, not that
a production on-call integration exists.

## SLO rules

`slo.yml` adds recording rules and provisional burn-rate alerts:

| Recorded signal | Definition |
| --- | --- |
| `opspilot:http_error_ratio5m` | 5xx share of server requests over 5m |
| `opspilot:http_p95_latency5m` | p95 server latency over 5m |
| `opspilot:outbox_pending_max` | highest pending outbox count across replicas |
| `opspilot:sla_breached_clocks` | SLA clocks currently in `breached` |

The alerts assume a 99.9% monthly availability objective and a 1.5s p95 latency objective. Both are
starting points: agree the real targets with the service owner, then adjust the thresholds and
re-run a staging load test. The rules are loaded from `/etc/prometheus/slo.yml` by
`docker-compose.yml`; update the ConfigMap or Prometheus Operator rule selector for other
deployments.

Counters are monotonic only until a process restarts; `rate()` over a short window can look
spurious right after a deploy. A single replica restart is expected to reset `http_server_requests`
counters.

## Production notes

- Scrape the API over the cluster network, not the public ingress.
- Keep `/actuator/prometheus` off the public listener or restrict it with network policy.
- Retain metrics according to incident-review needs; 15 days is configured locally.
- Dashboards are read-only provisioning; change them in Grafana and export, or edit the JSON.
