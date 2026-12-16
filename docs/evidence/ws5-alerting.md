# WS5 evidence - alert delivery and runbook links

Recorded: 2026-12-16. Relates to [`production-readiness.md`](../production-readiness.md) WS5 and M2.

This is a local wiring rehearsal. It proves that the checked-in rules and Alertmanager configuration
are valid, that every alert carries a severity and a resolvable runbook link, and that a synthetic
alert reaches a webhook receiver with a measured delay. It does **not** prove a production on-call
integration: the checked-in configuration still has a drop receiver and no credentials.

## Control

`scripts/alert-drill.py` uses Docker only:

1. runs `amtool check-config` against `platform/observability/alertmanager.yml`;
2. runs `promtool check rules` against `alerts.yml` (10 alerts) and `slo.yml` (3 alerts, 7 rules);
3. asserts every alert has a `severity` label and a `runbook_url` annotation, and that every anchor
   exists in `docs/runbook.md`;
4. asserts the checked-in configuration declares no external receiver (the gap stays explicit);
5. starts a disposable `python:3.13-alpine` webhook receiver and a disposable Alertmanager on a
   private Docker network, waits for gossip to settle, posts a synthetic `critical` alert through
   the Alertmanager v2 API, and measures API-accept to webhook-receipt;
6. posts the resolution and asserts a `resolved` notification arrives.

All containers, the network, and the temporary directory are removed in a `finally` block.

## Environment

| Item | Value |
| --- | --- |
| Date | 2026-12-16 |
| Source snapshot | commit `a93bb3d` plus the WS5 changes in this commit |
| Docker server | 29.10.1 |
| Python | 3.14.7 |
| Alertmanager | `prom/alertmanager:v0.28.1`, digest `sha256:27c475db5fb156cab31d5c18a4251ac7ed567746a2483ff264516437a39b15ba` |
| Prometheus tooling | `prom/prometheus:v3.5.0`, digest `sha256:63805ebb8d2b3920190daf1cb14a60871b16fd38bed42b857a3182bc621f4996` |
| Webhook receiver | `python:3.13-alpine`, digest `sha256:9ef1a599f863231c3d91e941389bfdc4a2d6070557243d54df1a4e57015b960e` |
| Network | Private bridge `opspilot-alert-drill-net`; Alertmanager published on `127.0.0.1` only |
| Receiver URL | `http://receiver:8088/alert` (drill-only alias) |
| Route timings | `group_wait: 1s`, `group_interval: 5s`, `repeat_interval: 1h` |

## Recorded run

```text
$ python scripts\alert-drill.py
PASS  docker server reachable: 29.10.1
PASS  amtool check-config: Checking '/tmp/alertmanager.yml'  SUCCESS
Found:
 - global config
 - route
 - 0 inhibit rules
 - 1 receivers
 - 0 templates
PASS  promtool accepts alerts.yml: Checking /tmp/rules.yml
  SUCCESS: 10 rules found; 10 alerts (expected 10)
PASS  promtool accepts slo.yml: Checking /tmp/rules.yml
  SUCCESS: 7 rules found; 3 alerts (expected 3)
PASS  every alert declares severity: 13 alerts checked
PASS  every alert annotates runbook_url: 13 alerts checked
PASS  every runbook_url anchor exists: 13 anchors resolved in docs/runbook.md
PASS  checked-in config has no external receiver: drop receiver only (production gap is explicit)
PASS  webhook receiver starts: python3 on opspilot-alert-drill-receiver
PASS  alertmanager ready: http://127.0.0.1:58176
PASS  alertmanager accepts the synthetic alert: HTTP 200
PASS  firing notification delivered: within 30s
PASS  payload identifies alert and severity: alertname=OpsPilotDrill severity=critical
PASS  payload carries summary and runbook link: summary='Synthetic alert delivery drill' runbook_url=https://github.com/bharath609/OpsPilot/blob/main/docs/runbook.md#opspilotdown
PASS  delivery latency within 10s: 1013 ms from API accept to webhook (group_wait=1s)
PASS  alertmanager accepts the resolution: HTTP 200
PASS  resolved notification delivered: within 30s

17/17 checks passed
```

## Findings fixed during the drill

- The synthetic alert went to `http://receiver:8088/alert`, but Docker resolves container names, not
  an arbitrary short name. Adding `--network-alias receiver` fixed DNS resolution.
- `python:3.13-alpine` provides `python3`, not `python`; the receiver now starts with `python3` and the
  drill asserts the container is running before posting the alert.
- The first notification after Alertmanager starts is delayed by about 10 seconds while single-node
  gossip settles. The drill waits for `gossip settled` so the measured 1013 ms reflects routing plus
  `group_wait` instead of startup.

## Limits

- The receiver is a drill fixture, not a paging provider; it stores payloads in a temporary file and
  is deleted afterwards.
- The measured latency is a single local sample with `group_wait: 1s`, not an SLA.
- No acknowledgement, escalation, rota, or credential handling was exercised.
- The checked-in Alertmanager configuration still drops notifications. Routing to email, chat, or a
  paging service requires credentials and an on-call decision outside this repository.
- The alert rules were validated and one synthetic alert was routed; no real incident was simulated
  against a running API.
