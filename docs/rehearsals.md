# Production readiness rehearsals

These rehearsals were executed locally on 2026-12-07 and 2026-12-08 against the current build. They
exercise the operational paths that do not require an external provider. They are **not** a
substitute for staging or production certification: no managed database, managed Redis, secret
manager, IdP, WAF, or real alert receiver was provisioned.

Environment: Windows 11, Docker Desktop, kind v1.32.2 (single control-plane node), local registry on
`localhost:5001`, disposable PostgreSQL 16 on host port `55433`, Redis 7 on port `6380`. The final
local deployment used the same PostgreSQL/Redis containers with the packaged jar and embedded SPA. A
later run used Docker Desktop's built-in Kubernetes v1.36.1 with the same disposable PostgreSQL and
an in-cluster Redis, exposed on `http://localhost` through a LoadBalancer service.

## Results

| Rehearsal | Result |
| --- | --- |
| Production preflight | Passed with a correct production environment; exited 1 for H2, a development JWT secret, insecure cookies, seed data, localhost origins, and an invalid pool size. |
| PostgreSQL logical backup/restore | `pg_dump -Fc` using the CronJob command, restored into `opspilot_restore`. Row counts matched for tenant, user, ticket, comment, audit, outbox, Flyway, role, and user-role tables. The API booted against the restored database and served 12 tickets. |
| Kubernetes rollout | Two API pods became ready in kind from the current jar. In-cluster health/readiness were `UP`, login and the ticket list worked, the SPA returned 200, `/actuator/prometheus` returned 200, `/v3/api-docs` returned 404, and the database was at Flyway v5 including the tenant MFA policy migration. |
| Docker Desktop Kubernetes deployment | Enabled Docker Desktop's built-in Kubernetes (v1.36.1) and applied `platform/k8s/docker-desktop.yaml`: 2/2 replicas ready against the disposable PostgreSQL and in-cluster Redis, Flyway v5 validated. The LoadBalancer exposed the app on `http://localhost`; health, SPA, login, tickets, Prometheus metrics, and the OpenAPI 404 check passed. The Playwright smoke suite and the full tenant-wide MFA flow passed against this deployment. |
| Public demo over a quick tunnel | Published the local LoadBalancer through a Cloudflare quick tunnel and added the generated origin to the API allow-list. `/actuator/health` returned 200 over HTTPS from outside the host, the Playwright smoke suite passed against the public URL, and a Pixel-class mobile viewport (390×664) completed login and the ticket list with no console errors. The tunnel is disposable and does not represent production ingress, TLS ownership, WAF, or an SLA. |
| Stable public demo (Tailscale Funnel) | Enabled Tailscale Funnel for a stable `https://<machine>.<tailnet>.ts.net` hostname and registered the origin with the API. Public health, SPA, login, ticket list, and Prometheus checks passed, the Playwright smoke suite passed, and an iPhone-13 viewport (390×664) completed login and the ticket list with no console errors. Funnel is a free personal-use demo path; it does not provide WAF, SLA, or production ingress. |
| Digest pinning | Pushed to the local registry, resolved digest `sha256:c09a7ee5cc2062cd35744302088c22cf8b2dd11eadd9e1835a7288ba78fc4170`, pinned the deployment, and rolled out 2/2 healthy pods. `scripts/pin-image.ps1` completed with exit 0. |
| Rollback | Deployed a deliberately broken image tag, then ran `scripts/rollback.ps1`. The previous digest-pinned revision was restored, 2/2 pods became ready, and health plus login still passed. |
| Alert routing | `promtool` accepted 10 alert rules and 7 SLO rules; `amtool` accepted the Alertmanager config. `scripts/alert-drill.py` passed 17/17: a synthetic critical alert posted to the Alertmanager API reached a disposable webhook receiver in 1013 ms, carried its `runbook_url`, and the resolved notification followed. An earlier rehearsal had Prometheus evaluate an alert and forward it to a local webhook. |
| Read-path load test | k6 ramped to 20 VUs for 3 minutes: 8,761 checks, 100% passed, 0% HTTP failures, p95 31.8 ms, average 28.95 ms, about 53 requests/second. This is a single-node local result, not a capacity guarantee. |
| Redis outage | With Redis-backed limiting, 10 logins succeeded and requests 11-12 returned 429. After stopping Redis, login still returned 200 through the local fallback, `opspilot_auth_rate_limit_redis_failures_total` incremented, and the warning was logged. |
| Admin MFA reset | Enrolled and activated TOTP for a user, confirmed a non-admin receives 403, reset as an admin (204), logged in without a second factor afterwards, and verified the `user.mfa.reset` audit entry. |
| Local PostgreSQL/Redis deployment | Started the packaged jar with the embedded SPA against PostgreSQL 16 and Redis 7. Flyway applied five migrations, health/readiness were `UP`, admin login and the ticket list worked, the SPA returned 200, `/actuator/prometheus` returned 200, and `/v3/api-docs` returned 404. |
| Tenant-wide MFA enforcement | Confirmed enabling the policy without MFA on the calling admin returns 400. Activated admin TOTP, enabled the policy, and forced a second account through `mfa/enroll/start` and `mfa/enroll/complete`; it received 10 recovery codes and a usable session. A consumed challenge returned 401, both accounts reported `mfaEnabled`, policy disable and audited admin resets restored password-only login, and `tenant.mfa_policy` / `user.mfa.reset` audit entries were present. |
| Tenant-wide MFA in Kubernetes | Re-ran the full policy, forced-enrollment, single-use challenge, and reset flow against the in-cluster deployment through the service; every check passed and the audit entries were recorded. |

## Rollback script fix found by the rehearsal

The first rollback attempt failed before contacting the cluster: PowerShell parsed
`"$Namespace/$Deployment:"` as a variable with a scope qualifier. The string is now
`"$Namespace/${Deployment}:"`. The script also keeps `kubectl` warnings on stderr from aborting the
run and relies on explicit exit-code checks instead.

## Still requires an external environment

These items remain open and must not be described as completed:

- Production OIDC/SSO onboarding with a customer IdP. The flow, account linking, tenant mapping,
  unlink, break-glass drill, and step-up confirmation are implemented and locally rehearsed.
- Signature-based WAF/bot protection in front of the ingress. The compose stack now has a TLS reverse
  proxy with quotas; the demo ingress does not.
- Secrets from a managed vault rather than a Kubernetes secret or the External Secrets template.
- PostgreSQL provider PITR and off-host backup certification. A local WAL-archive and
  `pg_basebackup` drill restored a deleted row to a timestamp (`docs/evidence/ws3-pitr.md`), but the
  archive is on the same host and no managed database was restored.
- Managed Redis with HA/failover. Only a single local Redis and its outage fallback were rehearsed.
- Capacity and failover certification on staging-sized infrastructure.
- Alert delivery to a real on-call receiver (Slack, PagerDuty, email, or similar) with credentials
  and escalation policy.

## Cleanup used for the rehearsal

```powershell
kind delete cluster --name opspilot
docker rm -f opspilot-registry opspilot-backup-drill opspilot-redis-drill
docker network rm opspilot-drill-net opspilot-alert-net
```

Remove `logs/` artifacts that contain local credentials or dumps before sharing the workspace.
