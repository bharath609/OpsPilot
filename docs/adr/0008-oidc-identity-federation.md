# ADR 0008 — OIDC identity federation

- **Status:** Accepted
- **Date:** 2026-12-10 · updated 2026-12-11
- **Deciders:** OpsPilot engineering
- **Related:** production-readiness WS1

## Context

OpsPilot currently authenticates users against local credentials: Argon2id password hashes,
account lockout, optional TOTP MFA, and tenant-wide MFA enforcement. That is sufficient for a
self-hosted demo and for organisations that want a local identity store, but it is a production
blocker for buyers who require enterprise SSO, central deprovisioning, conditional access, and
audit of authentication events in their own identity provider.

The application is multi-tenant and stateless: the API issues short-lived JWTs and rotating refresh
tokens, and does not rely on an HTTP session for API authorization. Any federation design must
preserve that model and must not turn the SPA into the holder of IdP tokens.

## Decision

Implement **OpenID Connect authorization-code flow with PKCE** as an optional authentication
method. OpsPilot remains the issuer of its own access and refresh tokens; the identity provider
authenticates the human and returns an ID token, and OpsPilot then performs its normal session
issuance.

Key rules:

1. **Provider-agnostic.** Configuration is driven by an issuer URL, client id, client secret,
   scopes, and claim mappings. Keycloak is the local development and test provider; Entra ID, Okta,
   and Google Workspace are documented production options.
2. **State, nonce, and PKCE are mandatory.** A short-lived `oidc_login_state` record stores the
   hashed state, hashed nonce, hashed PKCE verifier, tenant hint, and expiry. The callback accepts
   each value once and rejects replay, mismatch, and expiry.
3. **Identity is `(issuer, subject)`.** An `external_identity` row links the pair to a tenant user.
   Email is an attribute, not an identifier. **Email alone never links or merges accounts.**
4. **Tenant mapping is explicit.** A tenant is chosen before the redirect and is re-checked at the
   callback. When the ID token carries a `tenant` claim it must equal the tenant slug that started
   the flow, and an explicit mismatch is never overridden. When the provider cannot emit a claim, an
   administrator may configure one email domain per tenant: the sign-in is accepted only if the
   email is verified, its domain matches exactly, and a hosted-domain claim (`hd`, configurable)
   agrees when present. Two tenants cannot claim the same domain. This fallback only routes the
   sign-in; the account remains keyed by `(issuer, subject)`, so it cannot link or merge by email.
5. **Provisioning is policy.** Per tenant: `DISABLED`, `LINK_ONLY` (an administrator must link the
   account), or `AUTO_PROVISION` with a configured default role. The default is `DISABLED`.
   `AUTO_PROVISION` creates a new account for an unseen `(issuer, subject)` pair. If a local
   account already uses the asserted email, the login is rejected with `link_required` instead of
   being merged into that account. Linking is an explicit action taken by an authenticated user
   from the Security page, so control of the local account is proven with its password.
6. **No IdP tokens in the browser URL.** The callback redirects to the SPA with a single-use,
   short-lived exchange code. The SPA exchanges it for the normal OpsPilot access token and
   refresh cookie.
7. **Password login remains until SSO is proven.** A tenant may disable local passwords only after
   at least one administrator has a verified federated identity and a successful test login.
8. **Audit everything.** Start, success, failure, link, unlink, auto-provision, and policy changes
   are audit events with the issuer and subject (never the raw tokens).
9. **Unlinking is self-service but guarded.** The signed-in user can detach federated identities from
   the Security page. The API refuses when that would leave a tenant with password login disabled and
   no other administrator who has completed a federated sign-in. Unlink is audited.
10. **Sensitive actions require recent re-authentication.** Changing the tenant MFA or SSO policy and
    resetting another account's second factor require a short-lived step-up token obtained from
    `POST /api/v1/auth/step-up`. An account with MFA enabled confirms with a TOTP or recovery code;
    otherwise it confirms with the account password. The token is bound to the user and tenant,
    carries no roles, expires after five minutes by default, and is rejected as an access token.
    Confirmation attempts are rate limited together with the other credential endpoints.

## Alternatives considered

- **SAML 2.0.** Still common in large enterprises, but the implementation and XML security surface
  are larger. OIDC covers the target providers; a SAML bridge can be added at the IdP if needed.
- **Pass-through IdP access tokens.** Simpler in some architectures, but it couples API
  authorization to provider token lifetimes, claims, and revocation, and complicates tenant roles.
  OpsPilot keeps its own authorization model.
- **Social login (Google/GitHub) as the primary path.** Useful for a demo, unsuitable for
  enterprise tenant administration. It can be added later as an additional provider.
- **Implicit flow.** Rejected: tokens in URLs and no PKCE.
- **Auto-link by verified email.** Rejected: email ownership can change, and a malicious IdP or
  misconfiguration could take over an existing local account.

## Consequences

**Positive**

- Enterprise SSO, central deprovisioning, and IdP-side MFA/conditional access become available.
- Tenant identity remains authoritative in OpsPilot; authorization does not depend on IdP claims.
- The existing JWT, refresh-rotation, CSRF, and audit controls are reused unchanged.
- Keycloak provides a free, local, reproducible integration target.

**Negative / trade-offs**

- More configuration and failure modes: discovery, clock skew, key rotation, claim drift.
- A new table and cleanup job for expired login state.
- Account recovery still needs an operator runbook; self-service unlink covers the normal case but
  not a lost provider account.
- Provider-specific claim quirks require documentation and tests.
- SSO does not remove the need for local break-glass administration.

## Acceptance

- A user with no local password signs in through Keycloak and receives an OpsPilot session in the
  correct tenant with the configured role.
- Replayed state, wrong nonce, wrong issuer, expired state, unverified email, and cross-tenant
  subject are rejected and audited.
- Disabling SSO for a tenant immediately blocks new federated logins without affecting existing
  refresh tokens.
- A sensitive tenant-policy change or administrative MFA reset is refused without a recent
  confirmation, and a step-up token cannot authenticate an API request.
- The flow is covered by automated tests and a recorded local walkthrough.

## Evidence

- `OidcFlowIntegrationTest` — 16 end-to-end tests against a mock provider covering auto-provision,
  state and exchange-code replay, nonce mismatch, tenant mismatch, unverified email, unsigned
  tokens, `LINK_ONLY`, explicit linking and unlinking, the no-email-claim rule, the password-lockout
  guard, the last-federated-administrator unlink guard, and the verified-email-domain fallback
  (accepted, wrong domain, disagreeing hosted domain, explicit-claim precedence, duplicate-domain
  conflict).
- `docs/evidence/ws1-oidc-walkthrough.md` — recorded walkthrough against a live Keycloak realm:
  password sign-in, authenticated linking, `LINK_ONLY` federation, `/auth/me`, audit events, and
  session cookies.
- `docs/evidence/ws1-break-glass-drill.md` — recorded provider-outage drill: the tenant is locked
  out, an operator re-enables local passwords for that tenant in the database, access returns, and
  the policy is restored once the provider is back.
- `AbstractApiIntegrationTest.stepUpConfirmsTheAccountAndCannotBeUsedAsAnAccessToken` — the
  confirmation endpoint rejects a wrong secret, issues a short-lived token, rejects that token as
  bearer credentials, and rejects an access token used as a confirmation.
- `LoginRateLimitFilterTest.limitsStepUpConfirmationAttempts` — the confirmation endpoint shares the
  credential rate limiter.
- `docs/evidence/ws1-step-up.md` — recorded automated run, audit events, and a browser check for the
  step-up control.
- `platform/keycloak/` - reproducible local realm with tenant attributes and PKCE `S256`.

This evidence is local and test-based. A production identity provider, customer-owned tenant, and
external authentication review remain external prerequisites.
