# Alerting and on-call

This document defines severity, ownership, escalation, and runbook links for every OpsPilot alert. It
describes a target operating model, not a staffed service: the repository has no paging provider, no
rota, and no 24/7 coverage. The bundled Alertmanager drops notifications until a receiver is
configured.

The delivery path itself is rehearsed locally and recorded in
[`evidence/ws5-alerting.md`](evidence/ws5-alerting.md).

## Alert inventory

Thirteen alerts ship in two files:

| File | Alerts | Purpose |
| --- | --- | --- |
| `platform/observability/alerts.yml` | 10 | Availability, pipeline, security, and JVM signals |
| `platform/observability/slo.yml` | 3 | Error-budget burn for the provisional availability and latency objectives |

Every alert carries a `severity` label and a `runbook_url` annotation that resolves to a subsection of
[`runbook.md`](runbook.md#alert-response). `scripts/alert-drill.py` fails if an alert loses either.

## Severity

| Severity | Meaning | Response target | Escalation |
| --- | --- | --- | --- |
| `critical` | Users cannot use the service, event delivery is stopped, or data/security is at risk | Acknowledge within 5 minutes; begin the runbook immediately | Service owner within 15 minutes; incident commander if two criticals are open or data loss is suspected |
| `warning` | Degradation, budget burn, or a condition that becomes critical if ignored | Triage within one business day | Service owner at the next shift if still firing |

Severity is set per alert in the rule file. Do not lower a severity to silence it; fix the cause or
change the threshold with the service owner's agreement.

## Ownership

| Role | Owns | Notes |
| --- | --- | --- |
| Primary on-call operator | Acknowledgement, triage, running the linked runbook step, incident log | First responder for every alert |
| OpsPilot service owner | Code, schema, configuration, and threshold changes | Approves any change to severity or thresholds |
| Security lead | Suspected credential stuffing, abuse, or authentication bypass | Engaged for `OpsPilotAuthRateLimited` when abuse is likely |

No individual is named because this repository has no staffed rota. A real deployment must fill these
roles, publish a rota, and record the escalation contacts outside Git.

## Routing

The bundled configuration in `platform/observability/alertmanager.yml` groups by `alertname` and
`severity`, waits 30 seconds to batch a group, re-notifies a changed group every 5 minutes, and repeats
a firing group every 4 hours. Its `default` receiver drops notifications.

To add a real receiver, edit that file with the provider's integration block (`slack_configs`,
`pagerduty_configs`, `webhook_configs`, or `email_configs`) and supply credentials. Keep the resulting
file out of Git or store it as an encrypted secret; the checked-in file must stay credential-free.
The rehearsal in `scripts/alert-drill.py` shows the webhook shape without adding a real integration.

## Response matrix

| Alert | Severity | Owner | First step |
| --- | --- | --- | --- |
| `OpsPilotDown` | critical | On-call operator | Check health/readiness and process state; [runbook](runbook.md#opspilotdown) |
| `OpsPilotHighErrorRate` | critical | On-call operator | Find the failing endpoint; [runbook](runbook.md#opspilothigherrorrate) |
| `OpsPilotLatencyHigh` | warning | On-call operator | Compare API, database, and GC latency; [runbook](runbook.md#opspilotlatencyhigh) |
| `OpsPilotOutboxBacklog` | warning | On-call operator | Confirm relay lease and pending count; [runbook](runbook.md#opspilotoutboxbacklog) |
| `OpsPilotOutboxStalled` | critical | Service owner | Treat as event-delivery outage; [runbook](runbook.md#opspilotoutboxstalled) |
| `OpsPilotSlaBreaches` | warning | On-call operator | Identify ticket and tenant; [runbook](runbook.md#opspilotslabreaches) |
| `OpsPilotSchedulerInactive` | critical | Service owner | Check leases and renewal logs; [runbook](runbook.md#opspilotschedulerinactive) |
| `OpsPilotAuthRateLimited` | warning | Security lead | Confirm abuse versus a test loop; [runbook](runbook.md#opspilotauthratelimited) |
| `OpsPilotRedisRateLimiterDegraded` | warning | On-call operator | Check Redis and per-instance fallback; [runbook](runbook.md#opspilotredisratelimiterdegraded) |
| `OpsPilotHeapPressure` | warning | Service owner | Capture a heap histogram before restart; [runbook](runbook.md#opspilotheappressure) |
| `OpsPilotAvailabilitySloBurn` | critical | On-call operator | Early availability incident; [runbook](runbook.md#opspilotavailabilitysloburn) |
| `OpsPilotLatencySloBurn` | warning | Service owner | Decide capacity versus objective; [runbook](runbook.md#opspilotlatencysloburn) |
| `OpsPilotOutboxSloRisk` | warning | On-call operator | Act before the backlog is critical; [runbook](runbook.md#opspilotoutboxslorisk) |

## What is rehearsed and what is not

Rehearsed locally:

- `promtool` accepts the alert and SLO rule files; `amtool` accepts the Alertmanager configuration.
- A synthetic critical alert posted to the Alertmanager API reaches a local webhook receiver, including
  the `runbook_url` annotation, and the resolved notification follows.
- Delivery latency is measured and recorded in `docs/evidence/ws5-alerting.md`.

Not done:

- No real receiver, credentials, paging provider, rota, or acknowledgement tracking.
- No escalation automation, on-call schedule, or incident-management integration.
- Response targets above are documented expectations, not measured commitments.
