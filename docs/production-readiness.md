# Production readiness plan

Status: **active** · started 10 December 2026 · baseline `v0.1.0`

OpsPilot is a working, downloadable ITSM application and a production-shaped reference
implementation. It is **not yet a production service**: there is no managed infrastructure, no
external identity provider, no edge protection, no certified capacity, and no on-call integration.

This document is the control point for closing those gaps. It defines the workstreams, the order,
the evidence required to call each item done, and the external prerequisites that cannot be
satisfied from this workstation.

## Principles

1. **Evidence over claims.** An item is done when a test, drill, screenshot, or artifact proves it,
   not when code is merged.
2. **Local and free first.** Build and rehearse with Docker, Kubernetes, Keycloak, Prometheus,
   Alertmanager, Mailpit, k6, and OWASP ZAP before spending money.
3. **No silent production claims.** Anything that needs a cloud account, domain, certificate,
   identity provider, or on-call receiver stays marked *blocked* until it exists.
4. **Small, reversible increments.** Every change is reviewable, tested, and deployable on its own.
5. **Security gates in CI.** New code must pass tests, static analysis, dependency review, and the
   existing image scan before release.

## Workstreams

| # | Workstream | Outcome | Status |
| --- | --- | --- | --- |
| WS1 | Identity federation | OIDC/SSO login, account linking, tenant mapping, admin controls | **In progress** — ADR added; local Keycloak realm verified (discovery, PKCE S256, tenant claim); application flow next |
| WS2 | Edge protection | WAF, bot mitigation, TLS termination, request quotas | Planned |
| WS3 | Data durability | PostgreSQL PITR, Redis HA, tested restore | Planned |
| WS4 | Secrets management | External secret store, rotation, no secrets in Git | Planned |
| WS5 | Alerting and on-call | Real receiver, routing, escalation, runbooks | Planned |
| WS6 | Staging validation | Load, failover, rollback, backup drills with evidence | Planned |
| WS7 | Security assurance | CodeQL, dependency review, ZAP baseline, external pen test | **In progress** — CodeQL and Dependabot added |
| WS8 | Product integration gaps | Attachments, email, Kafka consumer, search | Backlog |
| WS9 | Demo hardening | Per-visitor accounts, access gate, data reset | Backlog |

## Milestones

### M1 — Production baseline controls

Exit criteria:

- [x] MIT licence and public downloadable release.
- [x] Reproducible release workflow with tests and checksums.
- [x] CodeQL analysis on every push and pull request.
- [x] Dependabot for Maven, npm, Docker, and GitHub Actions.
- [ ] Branch protection on `main` (requires repository settings access).
- [ ] General API quotas and request-size limits.
- [ ] Secret scanning and push protection confirmed enabled.

### M2 — Identity and edge

Exit criteria:

- [ ] OIDC authorization-code + PKCE login against a standards-compliant provider.
- [ ] Account linking by `(issuer, subject)`; no implicit email linking.
- [ ] Tenant mapping from a verified claim or configured domain.
- [ ] Admin can disable local passwords for a tenant after SSO is proven.
- [ ] Step-up authentication for sensitive admin actions.
- [ ] WAF/edge proxy in front of the app with rate limits, body limits, and TLS.
- [ ] ZAP baseline scan with no high findings.

### M3 — Durable data and operations

Exit criteria:

- [ ] PostgreSQL continuous archiving with a tested point-in-time restore.
- [ ] Redis master/replica with sentinels or managed HA; API survives failover.
- [ ] Secrets loaded from a secret manager; rotation rehearsed.
- [ ] Alertmanager routes to a real receiver; a synthetic alert reaches it.
- [ ] Backup copy stored off-cluster; restore drill recorded.
- [ ] Retention and privacy review signed off.

### M4 — Staging certification

Exit criteria:

- [ ] Staging environment sized like the intended production target.
- [ ] Load test at target concurrency with published latency/error results.
- [ ] Pod, node, and database failover drills with measured recovery time.
- [ ] Rollback drill from the previous release.
- [ ] External penetration test completed; critical/high findings fixed.
- [ ] Operational runbook reviewed against the staging drills.

## WS1 — Identity federation (active)

Decision: standard OpenID Connect authorization-code flow with PKCE. OpsPilot remains the token
issuer for its own API; the IdP authenticates the human, and OpsPilot issues its existing access
and refresh tokens after federation.

Plan:

1. **Local IdP** — Keycloak with an `opspilot` realm and a confidential client. Added under
   `platform/keycloak/`.
2. **Schema** — `external_identity` links `(issuer, subject)` to a tenant user; `oidc_login_state`
   stores short-lived state, nonce, and PKCE verifier hashes.
3. **Endpoints** — `GET /api/v1/auth/oidc/start`, `GET /api/v1/auth/oidc/callback`, and a one-time
   code exchange so the SPA never receives tokens in a URL.
4. **Provisioning** — configurable per tenant: link-only, auto-provision with a default role, or
   disabled. Email is never sufficient to link an existing account.
5. **Policy** — tenant admins can require SSO and disable password login once at least one admin
   has a verified federated identity.
6. **Tests** — mock OIDC discovery/token/JWKS server; state replay, nonce mismatch, wrong issuer,
   unverified email, cross-tenant subject, and disabled-tenant cases.
7. **Evidence** — end-to-end login through Keycloak locally, then a documented provider checklist
   for Entra ID, Okta, and Google Workspace.

Acceptance test: a user with no local password signs in through Keycloak, lands in the correct
tenant with the configured role, receives an OpsPilot access token, and appears in the audit trail.

## WS2 — Edge protection

Plan:

- Deploy a reverse proxy/WAF (Caddy or nginx + OWASP ModSecurity CRS) in the local staging stack.
- Enable request-body limits, header limits, connection limits, and per-IP quotas.
- Terminate TLS with locally trusted certificates; verify HSTS and redirect behaviour.
- Add bot/abuse controls only after measuring false positives.
- Run ZAP baseline and a small fuzz pass against the proxied endpoint.

Acceptance test: oversized bodies, malformed headers, and burst traffic are rejected at the edge
with useful problem details, while normal browser flows still pass.

## WS3 — Data durability

Plan:

- PostgreSQL: WAL archiving plus base backups (pgBackRest or `pg_basebackup` + archive_command) in
  the local cluster; restore to a timestamp and verify row counts.
- Redis: master/replica with three sentinels; kill the master and confirm the API degrades and
  recovers without losing rate-limit correctness.
- Document provider equivalents: managed PostgreSQL PITR, managed Redis HA, cross-zone replicas.

Acceptance test: restore to a point before a deliberate delete; the deleted row is absent and all
earlier rows are present. Redis failover completes with no API restart.

## WS4 — Secrets management

Plan:

- Local: SOPS + age or Sealed Secrets; no plaintext secrets in Git.
- Production: External Secrets Operator against a real secret manager.
- Rotate the JWT key with a dual-key overlap window; document forced logout behaviour.
- Remove the demo password from any non-demo environment.

Acceptance test: a fresh cluster starts with secrets sourced only from the secret store; rotating
the database password does not require a code change.

## WS5 — Alerting and on-call

Plan:

- Route Alertmanager to a real receiver (email, chat, or paging) in staging.
- Define severity, ownership, and escalation for every alert.
- Add runbook links to alert annotations.
- Fire a synthetic alert and record delivery time and acknowledgement.

Acceptance test: a deliberately stopped API produces a page/alert within the documented target and
the runbook resolves it.

## WS6 — Staging validation

Plan:

- Provision a staging namespace sized like the target.
- Run the k6 read path at target concurrency and record p50/p95/p99, error rate, CPU, and memory.
- Kill an API pod, a node, and the database; record recovery.
- Roll back one release and verify data compatibility.
- Publish results, including failures.

Acceptance test: published evidence for load, failover, rollback, and restore, with known limits.

## WS7 — Security assurance (active)

Completed:

- Trivy image scan in CI.
- CodeQL static analysis for Java and TypeScript.
- Dependabot updates for Maven, npm, Docker, and Actions.

Next:

- Enable GitHub secret scanning and push protection.
- Add dependency review on pull requests.
- Run OWASP ZAP baseline against staging.
- Commission an external penetration test and track findings to closure.

## WS8 — Product integration gaps (backlog)

- Attachments with object storage, size/type limits, and malware scanning.
- Inbound email-to-ticket with SPF/DKIM checks and attachment quarantine.
- Kafka consumer with idempotency, retry, and dead-letter handling.
- PostgreSQL full-text search or OpenSearch for larger corpora.
- Custom fields and configurable workflows only if evidence demands them.

## External prerequisites

These require accounts, money, or decisions outside the repository:

| Prerequisite | Needed for | Status |
| --- | --- | --- |
| Identity provider (Keycloak local is ready; Entra/Okta/Google for production) | WS1 | Local ready, production blocked |
| Domain and TLS certificate | WS2 | Blocked |
| Cloud or colocation target | WS2–WS6 | Blocked |
| Managed PostgreSQL with PITR | WS3 | Blocked |
| Managed Redis with HA | WS3 | Blocked |
| Secret manager | WS4 | Blocked |
| Alert receiver / paging service | WS5 | Blocked |
| External penetration tester | WS7 | Blocked |

## Status discipline

- Update the status table and milestone checklists in the same change that produces the evidence.
- Keep "not done" explicit. A blocked item is not a failure; an unmarked gap is.
- Re-run the relevant drill after any change to security, persistence, or deployment.
