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
| WS1 | Identity federation | OIDC/SSO login, account linking, tenant mapping, admin controls | **In progress** — flow implemented and tested; live Keycloak walkthrough recorded; provider guidance documented; production IdP outstanding |
| WS2 | Edge protection | WAF, bot mitigation, TLS termination, request quotas | **In progress** — nginx TLS proxy with per-IP quotas and size limits implemented and drilled; WAF, bot controls, and ZAP outstanding |
| WS3 | Data durability | PostgreSQL PITR, Redis HA, tested restore | **In progress** — local WAL/base-backup PITR drill recorded; provider PITR, app-schema restore, and Redis HA outstanding |
| WS4 | Secrets management | External secret store, rotation, no secrets in Git | **In progress** — environment-variable sourcing, gitignored `.env`, and a tracked compose template; SOPS/age path documented, not installed |
| WS5 | Alerting and on-call | Real receiver, routing, escalation, runbooks | **In progress** — 13 alerts have severity and runbook links; local webhook delivery and resolution rehearsed; real receiver outstanding |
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
- [x] General API quotas and request-size limits: the nginx edge proxy enforces per-IP request and
      connection quotas, a 2 MB body limit, and an 8 KB per-header limit; the application adds its
      own login/refresh/MFA limits. Evidence in
      [`evidence/ws2-edge.md`](evidence/ws2-edge.md).
- [ ] Secret scanning and push protection confirmed enabled.

### M2 — Identity and edge

Exit criteria:

- [x] OIDC authorization-code + PKCE login against a standards-compliant provider (local Keycloak;
      evidence in [`evidence/ws1-oidc-walkthrough.md`](evidence/ws1-oidc-walkthrough.md)).
- [x] Account linking by `(issuer, subject)`; no implicit email linking
      (`OidcFlowIntegrationTest`, `autoProvisionNeverClaimsAnExistingLocalAccount`).
- [x] Self-service unlink with an audit event and a last-federated-administrator guard
      (`linkedIdentitiesCanBeListedAndUnlinked`,
      `unlinkingTheLastFederatedAdministratorIsRefusedWhenPasswordsAreOff`).
- [x] Break-glass runbook for a provider outage with a recorded drill
      ([`evidence/ws1-break-glass-drill.md`](evidence/ws1-break-glass-drill.md)).
- [x] Tenant mapping from a verified `tenant` ID-token claim equal to the tenant slug.
- [x] Domain-based fallback for providers that cannot emit a custom claim: one verified email domain
      per tenant, optional hosted-domain (`hd`) corroboration, explicit claims take precedence, and
      duplicate domains are refused. Covered by `OidcFlowIntegrationTest`
      (`emailDomainFallbackProvisionsWhenTheProviderCannotEmitATenantClaim`,
      `emailDomainFallbackRejectsAnotherDomain`,
      `emailDomainFallbackRejectsADisagreeingHostedDomain`,
      `anExplicitTenantClaimIsNeverOverriddenByTheEmailDomain`,
      `twoTenantsCannotClaimTheSameEmailDomain`). This routes the tenant only; identity remains
      `(issuer, subject)`, so it is not email linking.
- [x] Admin can disable local passwords for a tenant after SSO is proven
      (`disablingPasswordsRequiresALinkedAdministrator`).
- [x] Step-up authentication for sensitive admin actions: tenant MFA/SSO policy changes and
      administrative MFA resets require a short-lived confirmation token from
      `POST /api/v1/auth/step-up`.
- [x] Edge proxy in front of the app with rate limits, body/header limits, and TLS: nginx in
      `platform/edge`, wired into `platform/docker/compose.yaml`, with a recorded drill in
      [`evidence/ws2-edge.md`](evidence/ws2-edge.md). It is a reverse proxy with quotas, not a WAF;
      no ModSecurity CRS or bot detection is deployed.
- [ ] ZAP baseline scan with no high findings.

Production identity provider onboarding (a customer-owned Entra ID, Okta, or Google Workspace
tenant), an external authentication review, and a provider-outage drill in a real environment remain
external prerequisites. Nothing above claims those are done.

### M3 — Durable data and operations

Exit criteria:

- [x] PostgreSQL continuous archiving with a tested point-in-time restore: local WAL-archive and
      `pg_basebackup` drill with a timestamp target
      ([`evidence/ws3-pitr.md`](evidence/ws3-pitr.md)). Provider PITR and an off-host archive remain
      open.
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

Implemented:

1. **Local IdP** — Keycloak with an `opspilot` realm, confidential client, PKCE `S256`, tenant
   attributes, and an `ADMIN` realm role. Under `platform/keycloak/`.
2. **Schema** — `external_identity` links `(issuer, subject)` to a tenant user; `oidc_login_state`
   stores hashed state, nonce, and browser binding plus the PKCE verifier; `oidc_exchange_code`
   carries the single-use SPA hand-off. `V6__oidc_identity.sql`; the optional domain fallback is
   `V7__sso_domain.sql`.
3. **Endpoints** — `GET /api/v1/auth/oidc/start`, `GET /api/v1/auth/oidc/callback`,
   `POST /api/v1/auth/oidc/exchange`, `POST /api/v1/auth/oidc/link/start`,
   `GET`/`DELETE /api/v1/auth/oidc/link`, and `GET /api/v1/auth/oidc/config`. The SPA never receives
   provider tokens or OpsPilot tokens in a URL. Linking and unlinking are authenticated actions; the
   last-federated-administrator guard prevents a password-less tenant from being stranded.
4. **Provisioning** — per tenant `DISABLED` (default), `LINK_ONLY`, or `AUTO_PROVISION` with a
   default role. `AUTO_PROVISION` creates accounts but never claims an existing account whose email
   matches; the owner must link explicitly from the Security page while authenticated. Email alone
   never links or merges accounts.
5. **Policy** — administrators set the mode, default role, optional email-domain fallback, and
   password-login switch at `PUT /api/v1/tenant/sso-policy`. Disabling passwords is refused until an
   administrator has completed a federated sign-in, and the change is audited.
6. **Tests** — mock discovery/token/JWKS provider. `OidcFlowIntegrationTest` (16 tests) covers
   auto-provision, state and exchange replay, nonce mismatch, tenant mismatch, unverified email,
   unsigned tokens, `LINK_ONLY`, explicit linking and unlinking, no email-claim linking, the
   password-lockout guard, the last-federated-administrator unlink guard, and the verified-domain
   fallback including wrong domain, disagreeing `hd`, explicit-claim precedence, and duplicate
   domains.
7. **Evidence** — live Keycloak walkthrough recorded in
   [`evidence/ws1-oidc-walkthrough.md`](evidence/ws1-oidc-walkthrough.md), showing password sign-in,
   account linking, a `LINK_ONLY` federated login, `/auth/me`, audit events, and session cookies.
8. **Provider guidance** — [`oidc-provider-checklist.md`](oidc-provider-checklist.md) lists the
   requirements and setup steps for Entra ID, Okta, and Google Workspace, including the verified
   email-domain fallback for providers that cannot emit a custom tenant claim. Guidance only; no
   production provider is connected.
9. **Break-glass** — [`runbook.md`](runbook.md#identity-provider-outage-break-glass) documents the
   provider-outage recovery path. `scripts/break-glass-drill.py` rehearses it against PostgreSQL and
   the local Keycloak fixture; the transcript is in
   [`evidence/ws1-break-glass-drill.md`](evidence/ws1-break-glass-drill.md).
10. **Step-up confirmation** — `POST /api/v1/auth/step-up` re-confirms the signed-in account before a
    sensitive change. Tenant MFA/SSO policy changes reject an unconfirmed request with
    `step_up_required`; the Admin page asks for the password or authenticator code first. Covered by
    `stepUpConfirmsTheAccountAndCannotBeUsedAsAnAccessToken`,
    `limitsStepUpConfirmationAttempts`, and the confirmation assertions in
    `OidcFlowIntegrationTest`.

Remaining in WS1:

- [ ] Production identity provider onboarding, which requires a customer-owned tenant.

Acceptance test: a user with no local password signs in through Keycloak, lands in the correct
tenant with the configured role, receives an OpsPilot access token, and appears in the audit trail.

## WS2 — Edge protection

Implemented in `platform/edge` and wired into `platform/docker/compose.yaml`:

- nginx 1.30 terminates TLS 1.2/1.3 on `https://localhost:8443`; `http://localhost:8088`
  permanently redirects to it. The certificate is generated locally by `scripts/edge-cert.ps1` and
  is not committed.
- Per-IP request quotas (5 r/s for `/api/v1/auth/`, 50 r/s elsewhere), concurrent-connection quotas
  (20 for auth, 50 elsewhere), a 2 MB body limit, 8 KB per-header lines, and 10 s body/header
  timeouts.
- Rejections return `application/problem+json` with stable codes: `payload_too_large` (413),
  `rate_limited` (429), `connection_limited` (503), and `edge_bad_request` (400). HSTS,
  `X-Content-Type-Options`, `X-Frame-Options`, and `Referrer-Policy` are set at the edge and the
  nginx version is hidden.
- The API trusts `X-Forwarded-For` only in this compose deployment
  (`OPSPILOT_TRUST_FORWARDED_HEADERS=true`) so rate limiting and audit see the caller rather than
  the proxy. The direct API port is bound to `127.0.0.1` for local debugging.
- `scripts/edge-drill.py` exercises the normal browser flow and each rejection path. Recorded run:
  [`evidence/ws2-edge.md`](evidence/ws2-edge.md).

Acceptance test: oversized bodies, malformed headers, and burst traffic are rejected at the edge
with useful problem details, while normal browser flows still pass. Met by the drill above.

Remaining:

- OWASP ModSecurity CRS or a managed WAF, if a deployment needs signature-based filtering. The
  current proxy has no request-inspection rules.
- Bot/abuse controls, only after measuring false positives.
- OWASP ZAP baseline and a fuzz pass against the proxied endpoint (tracked in WS7).
- Real TLS certificates and a public DNS name; the local listener is self-signed.

## WS3 — Data durability

PostgreSQL PITR, recorded locally:

- [x] `platform/durability` runs PostgreSQL 16 with `archive_mode=on` and an `archive_command`;
  `scripts/pitr-drill.py` takes a base backup, records a target, deletes a row, restores to the
  target, and verifies that the deleted row is back while a later write is absent. Evidence:
  [`evidence/ws3-pitr.md`](evidence/ws3-pitr.md).
- [ ] Off-host or object-storage WAL archive with retention, encryption, and a backup catalog.
- [ ] Provider PITR (managed PostgreSQL) and a restore of a seeded OpsPilot schema in staging.
- [ ] Measured RPO/RTO, scheduled restore rehearsals, and alerts on archive failures.

Redis HA is not started. Plan: master/replica plus three sentinels, wire Spring Boot's
`spring.data.redis.sentinel.*` properties, kill the master, and confirm authentication rate limiting
continues without an API restart. Document managed Redis HA and cross-zone replicas as the provider
equivalent.

Acceptance test: restore to a point before a deliberate delete; the deleted row is present again and
writes after that point are absent. Redis failover completes with no API restart. The PostgreSQL half
is met at the database level by the drill above; provider PITR, an app-schema restore, and the Redis
half remain.

## WS4 — Secrets management

Exit criteria:

- [x] No deployment secret is committed. `.gitignore` excludes `.env` at every level and `data/`;
  `platform/docker/.env.example` is a tracked template with placeholders only. The seeded demo
  password is a documented public fixture ([`public-demo.md`](public-demo.md)) and cannot be enabled
  under `prod`. The `prod` profile refuses the development signing key, a key under 32 bytes,
  insecure cookies, seed data, localhost origins, or H2.
- [x] Secret handling and rotation are documented in [`secrets.md`](secrets.md).
- [ ] External Secrets Operator against a real secret manager; no managed store is available here.
- [ ] Rotate the JWT key with a dual-key overlap window; the current rotation invalidates every
  access token and is documented as a forced logout.
- [ ] Remove the demo password from any non-demo environment; not started.
- [ ] Confirm GitHub secret scanning and push protection are enabled (repository settings access
  required).

SOPS + age is the chosen path for encrypted secrets in Git, documented in
[`secrets.md`](secrets.md#sops-and-age-not-installed). It is not installed and no encrypted artifact
exists.

Acceptance test: a fresh cluster starts with secrets sourced only from the secret store; rotating
the database password does not require a code change. Not met: the cluster still reads environment
variables and the secret store is absent.

## WS5 — Alerting and on-call

Exit criteria:

- [x] Severity, ownership, escalation, and response targets are defined for every alert in
  [`alerting.md`](alerting.md); each of the 13 alerts carries a `severity` label and a `runbook_url`
  annotation that resolves to a subsection of [`runbook.md`](runbook.md#alert-response).
- [x] The rule files validate with `promtool` and the Alertmanager configuration with `amtool`; a
  synthetic critical alert was delivered to a local webhook receiver in 1013 ms and the resolved
  notification followed. Evidence: [`evidence/ws5-alerting.md`](evidence/ws5-alerting.md).
- [ ] Route Alertmanager to a real receiver (email, chat, or paging) in staging.
- [ ] Fire a synthetic alert through that receiver and record delivery, acknowledgement, and
  escalation against the documented targets.
- [ ] Rehearse a deliberately stopped API and confirm the runbook resolves it.

The checked-in configuration still uses a drop receiver, so alerts are visible only in the
Alertmanager UI. Response targets in [`alerting.md`](alerting.md) are expectations, not commitments,
and there is no rota, paging provider, or acknowledgement tracking.

Acceptance test: a deliberately stopped API produces a page/alert within the documented target and
the runbook resolves it. Not met: the delivery path is proven locally, but no real receiver or
on-call integration exists.

## WS6 — Staging validation

Exit criteria:

- [ ] Staging environment sized like the intended production target.
- [ ] k6 read path at target concurrency with published p50/p95/p99, error rate, CPU, and memory.
- [ ] API pod, node, and database failure drills with measured recovery.
- [ ] Rollback of the previous release across a schema change, with compatibility verified.
- [ ] OpsPilot-schema PITR restore in staging.
- [ ] Results published, including failures.

Rehearsed locally, but not a staging certification:

- A single-node 20-VU k6 read-path run passed every check (8,761 checks, 0% HTTP failures, p95
  31.8 ms); see [`rehearsals.md`](rehearsals.md).
- A digest-pinned rollout and `scripts/rollback.ps1` restored the previous revision with 2/2 pods
  ready and login still working.
- Logical dump/restore and the local WAL PITR drill are recorded in [`rehearsals.md`](rehearsals.md)
  and [`evidence/ws3-pitr.md`](evidence/ws3-pitr.md).

Acceptance test: published evidence for load, failover, rollback, and restore, with known limits.
Not met: no staging environment sized like a target, no target-concurrency run, no node or database
failover, and no rollback across a schema migration.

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
| Alert receiver / paging service | WS5 | Blocked — local webhook delivery and resolution rehearsed; a real receiver is still required |
| External penetration tester | WS7 | Blocked |

## Status discipline

- Update the status table and milestone checklists in the same change that produces the evidence.
- Keep "not done" explicit. A blocked item is not a failure; an unmarked gap is.
- Re-run the relevant drill after any change to security, persistence, or deployment.
