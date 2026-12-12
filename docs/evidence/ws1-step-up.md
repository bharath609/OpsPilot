# WS1 evidence - step-up confirmation for sensitive actions

Recorded: 2026-12-12. Relates to [ADR 0008](../adr/0008-oidc-identity-federation.md) and
[`production-readiness.md`](../production-readiness.md) WS1/M2.

This records an automated control, not a production incident. It uses the H2 and PostgreSQL test
databases and a mock OpenID Connect provider. Nothing here claims a customer environment has been
tested.

## Control

Changing the tenant MFA or SSO policy, or resetting another account's second factor, requires a
recent confirmation of the signed-in account:

- `POST /api/v1/auth/step-up` accepts a TOTP/recovery code when the account has MFA, otherwise the
  account password.
- The response is a five-minute token (configurable with `opspilot.auth.step-up-ttl`) bound to the
  user and tenant. It is sent on the sensitive request as `X-Step-Up-Token`.
- The token carries no roles and is rejected by the bearer-token filter, so it cannot authenticate
  an API request. An access token is likewise rejected by the step-up guard.
- Missing or invalid confirmation returns `403` with code `step_up_required` before the policy is
  changed.
- Confirmation attempts share the credential rate limiter (`opspilot.auth.rate-limit.mfa-per-minute`).
- `auth.step_up` and `auth.step_up.reject` are written to the audit trail.

## Environment

| Item | Value |
| --- | --- |
| JDK | 21.0.13.1 |
| Maven | 3.9.16 |
| Spring Boot | 4.2.0 |
| Test databases | H2 in PostgreSQL mode; PostgreSQL 16 via Testcontainers |
| Frontend check | `npm run build` in `apps/web` |

## Commands and results

```powershell
# repository root, with JAVA_HOME pointing at JDK 21
mvn -o test
```

Summary observed on 2026-12-12:

```
Tests run: 75, Failures: 0, Errors: 0, Skipped: 0
BUILD SUCCESS
```

Relevant classes:

| Class | Tests | Result |
| --- | --- | --- |
| `H2ApiIntegrationTest` | 17 | pass |
| `PostgresApiIntegrationTest` | 18 | pass |
| `OidcFlowIntegrationTest` | 16 | pass |
| `LoginRateLimitFilterTest` | 4 | pass |

```powershell
cd apps/web
npm run build
```

`tsc -b` and `vite build` completed without errors.

## Cases exercised

- `stepUpConfirmsTheAccountAndCannotBeUsedAsAnAccessToken`: a wrong password is rejected; the correct
  password returns a token with a positive lifetime; that token gets `401` on `/api/v1/auth/me`; an
  access token presented as `X-Step-Up-Token` gets `403`.
- `adminCanResetAnotherUsersMfaAndTheResetIsAudited`: an unconfirmed administrative reset gets `403`
  `step_up_required`; a confirmed reset returns `204` and writes `user.mfa.reset`.
- `tenantMfaPolicyForcesEnrollmentForAccountsWithoutASecondFactor`: enabling and restoring the
  policy requires confirmation, using the password before enrollment and a TOTP code afterwards.
- `limitsStepUpConfirmationAttempts`: the third confirmation attempt in the window gets `429`.
- `OidcFlowIntegrationTest`: SSO policy changes that expect a business outcome are made with a
  step-up token; requests without one and with an access token instead are rejected.

## Browser check

On 2026-12-12, against the packaged `opspilot-api-0.1.0.jar` serving the built SPA, with an H2 file
database (`data/stepup-check`):

1. Signed in at `http://localhost:8080` as `admin@acme.test`.
2. Opened Administration, then the Tenant tab. The "Confirm sensitive changes" field and the
   single sign-on form are visible.
3. Entered a wrong confirmation value and saved the SSO policy. The page showed `Invalid password`
   and the policy did not change.
4. Entered the account password and saved again. `PUT /api/v1/tenant/sso-policy` returned `200`,
   and the confirmation field was cleared.
5. The newest audit events were, in order: `tenant.sso_policy`, `auth.step_up`, and
   `auth.step_up.reject`.

![Admin tenant tab with the step-up confirmation field](ws1-step-up-admin.jpeg)

The check left the demo tenant's SSO mode at `DISABLED`; it only set the optional email-domain
fallback in the throwaway database.

## Not covered by this evidence

- A production identity provider is not connected. Provider onboarding remains external.
- Step-up for an MFA-enabled account is covered by the automated policy test, not by a browser
  click-through.
- Only Chromium was exercised; no cross-browser matrix is recorded.
