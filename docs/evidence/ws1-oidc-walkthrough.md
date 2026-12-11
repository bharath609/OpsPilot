# WS1 evidence — OIDC account linking and federated sign-in

Recorded: 2026-12-11 · production-readiness WS1 · relates to
[ADR 0008](../adr/0008-oidc-identity-federation.md)

This is a recorded local walkthrough, produced by a script rather than typed by hand, so it can be
repeated after any change to the flow. It proves the API and the local Keycloak fixture interoperate
for account linking and federated sign-in. It does **not** prove that a customer production identity
provider is configured or reviewed; that remains an external prerequisite.

## Environment

| Item | Value |
| --- | --- |
| Application | `opspilot-api-0.1.0.jar` built from this tree |
| Jar size / SHA-256 | 118,263,372 bytes / `d69484295714ebca9fb7c29279b27e4fa9359a54816990719ed5ac8ec0086e14` |
| Database | H2 in PostgreSQL mode, in-memory (`jdbc:h2:mem:oidcwalk3`) |
| Identity provider | Keycloak 26.0 from `platform/keycloak/compose.yaml`, realm `opspilot` |
| Issuer | `http://127.0.0.1:8081/realms/opspilot` |
| Client | `opspilot-api`, confidential, PKCE `S256` |
| Tenant | `acme` (seeded demo tenant) |
| User | `admin@acme.test` / `Passw0rd!` (public demo credential) |

Application environment:

```powershell
$env:OPSPILOT_DB_URL = "jdbc:h2:mem:oidcwalk3;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH;DB_CLOSE_DELAY=-1"
$env:OPSPILOT_OIDC_ENABLED = "true"
$env:OPSPILOT_OIDC_ISSUER = "http://127.0.0.1:8081/realms/opspilot"
$env:OPSPILOT_OIDC_CLIENT_ID = "opspilot-api"
$env:OPSPILOT_OIDC_CLIENT_SECRET = "dev-only-opspilot-oidc-secret"
$env:OPSPILOT_OIDC_REDIRECT_URI = "http://localhost:8080/api/v1/auth/oidc/callback"
java -jar apps/api/target/opspilot-api-0.1.0.jar
```

## Steps performed by `scripts/oidc-walkthrough.py`

1. Sign in with the seeded local password to obtain an OpsPilot access token.
2. Set the `acme` SSO policy to `LINK_ONLY`, leaving password login enabled.
3. Call `POST /api/v1/auth/oidc/link/start` with that token, follow the returned provider URL,
   submit the Keycloak login form, and confirm the callback lands on `/security?sso_linked=1`.
4. Start a normal federated sign-in at `GET /api/v1/auth/oidc/start?tenant=acme`, reuse the
   provider session, and receive a single-use `sso_code` on `/login`.
5. Exchange the code at `POST /api/v1/auth/oidc/exchange` and confirm an OpsPilot session.
6. Read `/api/v1/auth/me` with the new token and check the audit trail.
7. Check that the refresh and CSRF cookies were set.

## Recorded output

```text
1. password    signing in as admin@acme.test
   session     OpsPilot token for 92d5d65a-1dcc-4d58-9ad3-3fb901fc1b20 in tenant acme
2. policy      enabling LINK_ONLY for tenant acme (password login stays on)
3. link        starting the authenticated account link
   login       submitting credentials for admin@acme.test
   linked      identity attached to the signed-in account (http://localhost:8080/security?sso_linked=1)
4. sso         starting federated sign-in for tenant acme
   provider    existing provider session reused
   callback    single-use code received (43 chars)
5. exchange    OpsPilot session issued for admin@acme.test in tenant acme (roles: ADMIN)
6. verify      /auth/me returns Avery Admin <admin@acme.test>
7. audit       auth.oidc.link, auth.oidc.start, auth.oidc.login recorded
8. cookies     opspilot_rt is HttpOnly; opspilot_csrf double-submit token set

PASS: account linking and OIDC authorization-code + PKCE sign-in worked end to end.
```

Server-side confirmation from the same run:

```text
Linked federated identity 73316f5d-71cb-44bb-a1cd-9ff7557233a4 to user 92d5d65a-1dcc-4d58-9ad3-3fb901fc1b20 in tenant acme
```

The link event is recorded against the signed-in user, not resolved from the email claim. A separate
automated test (`autoProvisionNeverClaimsAnExistingLocalAccount`) proves that an `AUTO_PROVISION`
tenant rejects a provider identity whose email matches an existing local account with
`link_required` instead of merging the accounts.

## What this proves

- The authorization-code + PKCE flow completes against a standards-compliant provider.
- The `tenant` ID-token claim is enforced against the tenant that started the flow.
- An existing account is linked only after the caller proves control of it with an OpsPilot session.
- The callback hands the SPA a single-use code; no provider or OpsPilot token appears in a URL.
- The resulting session works for `/auth/me`, carries the user's existing roles, and sets the
  HttpOnly refresh cookie and CSRF double-submit token.
- `auth.oidc.link`, `auth.oidc.start`, and `auth.oidc.login` reach the audit trail.
- Disabling password login is refused until an administrator has linked an identity **and**
  completed a federated sign-in (`disablingPasswordsRequiresALinkedAdministrator`).

## What this does not prove

- Any production identity provider (Entra ID, Okta, Google Workspace) or customer tenant.
- Provider outage, key rotation, clock-skew, or conditional-access behaviour in a real environment.
- Break-glass recovery or step-up authentication.
- WAF, TLS, or edge rate limiting in front of the endpoint.

Automated coverage for the rejection paths (replay, nonce mismatch, tenant mismatch, unverified
email, unsigned token, `LINK_ONLY`, password-lockout guard) is in
`apps/api/src/test/java/com/opspilot/app/oidc/OidcFlowIntegrationTest.java`.
