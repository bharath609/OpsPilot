# OIDC provider checklist

Status: **guidance, not a completed production integration.** The flow is implemented and tested
against a mock provider and the local Keycloak fixture (see
[`evidence/ws1-oidc-walkthrough.md`](evidence/ws1-oidc-walkthrough.md)). No customer-owned Entra ID,
Okta, or Google Workspace tenant has been connected yet. An item is only "done" after it is run
against a real provider and the result is recorded.

## What every provider must support

OpsPilot implements the OpenID Connect authorization-code flow with PKCE (`S256`). A provider works
without code changes only when all of the following hold.

| Requirement | Detail |
| --- | --- |
| Discovery | `<issuer>/.well-known/openid-configuration` publishes `authorization_endpoint`, `token_endpoint`, `jwks_uri`, and `issuer`. |
| Flow | `response_type=code` with PKCE `S256`. Implicit and hybrid flows are not used. |
| Signing | ID tokens signed with RSA (`RS256`) or EC (`ES256`). `none` and HMAC (`HS*`) are rejected. |
| Issuer | `iss` equals the configured issuer exactly. |
| Audience | `aud` contains the configured client id. |
| Client authentication | The token endpoint accepts `client_id` and `client_secret` in the request body (`client_secret_post`). HTTP Basic only is not supported yet. |
| Redirect URI | Exactly the configured `OPSPILOT_OIDC_REDIRECT_URI`, e.g. `https://opspilot.example.com/api/v1/auth/oidc/callback`. |
| Email | An `email` claim, verified (`email_verified=true`) unless `OPSPILOT_OIDC_REQUIRE_VERIFIED_EMAIL=false`. |
| Tenant claim | A claim whose name matches `OPSPILOT_OIDC_TENANT_CLAIM` (default `tenant`) and whose value equals the OpsPilot tenant slug that started the flow. Alternatively, a verified email in the tenant's configured domain (with a matching `hd` when present). |
| Session | No IdP-initiated (unsolicited) responses. OpsPilot always starts the flow and binds it to the browser. |

The tenant claim is the preferred mapping: OpsPilot compares it to the tenant slug, so the value must
be a stable, human-chosen identifier such as `acme`. If the provider cannot emit a claim, an
administrator can configure one email domain per tenant instead. That fallback accepts only a
verified email whose domain matches exactly, and it still keys the account by `(issuer, subject)`, so
it never links or merges an account by email. Two tenants cannot claim the same domain, and an
explicit `tenant` claim always takes precedence.

## Application settings

```text
OPSPILOT_OIDC_ENABLED=true
OPSPILOT_OIDC_ISSUER=https://<provider-issuer>
OPSPILOT_OIDC_CLIENT_ID=<client id>
OPSPILOT_OIDC_CLIENT_SECRET=<client secret>
OPSPILOT_OIDC_REDIRECT_URI=https://<opspilot-host>/api/v1/auth/oidc/callback
OPSPILOT_OIDC_PROVIDER_NAME=<button label>
OPSPILOT_OIDC_TENANT_CLAIM=tenant
OPSPILOT_OIDC_HOSTED_DOMAIN_CLAIM=hd
OPSPILOT_OIDC_SCOPES=openid profile email
```

Keep the client secret in the secret store, not in a compose file or environment dump. The local
Keycloak secret in this repository is a public test value and must never be reused.

## Entra ID (Microsoft)

1. Register an application in the customer tenant. Use **single tenant** unless the customer
   explicitly wants one application to serve several tenants.
2. Add a **Web** redirect URI equal to `OPSPILOT_OIDC_REDIRECT_URI`. Do not enable implicit flows.
3. Create a client secret (or certificate; certificate authentication is not implemented yet) and
   store it in the secret manager.
4. Issuer: `https://login.microsoftonline.com/<tenant-id>/v2.0`.
5. Enable the `email` optional claim and ensure `email_verified` is emitted where the account type
   supports it. Guest accounts often do not, so decide whether guests are allowed.
6. Emit the `tenant` claim. Entra does not expose an arbitrary claim by default; use a claims
   mapping policy (or an attribute the policy can read) so the token contains
   `tenant: <opspilot-slug>`. Verify the claim in a decoded token before enabling SSO.
7. Grant admin consent for the requested scopes.

Provider-specific risk: conditional access and MFA are enforced by Entra, not OpsPilot. Agree with
the customer whether OpsPilot's own TOTP remains required.

## Okta

1. Create an OIDC **Web Application** in the customer org, or use a custom authorization server.
2. Redirect URI: `OPSPILOT_OIDC_REDIRECT_URI`. Grant type: authorization code. Enable PKCE.
3. Client authentication: client secret sent in the request body.
4. Issuer: the org authorization server (`https://<org>.okta.com`) or
   `https://<org>.okta.com/oauth2/<auth-server-id>`.
5. Add a `tenant` claim on the ID token with a static value or an expression that resolves to the
   OpsPilot slug.
6. Confirm `email` and `email_verified` are in the ID token. Okta may require the `email` scope and
   an explicit claim mapping.
7. Assign the application to the intended groups; group-to-role mapping is not automated.

## Google Workspace

Direct Google OIDC does not let an application add arbitrary claims to the ID token. The only
tenant-like signal is the `hd` (hosted domain) claim. Two options:

- **Email-domain fallback (implemented).** Set the tenant's email domain to the Google Workspace
  domain under **Admin → Single sign-on → Email domain fallback**. Google must return a verified
  `email` and the `hd` claim must agree when it is present. The sign-in is routed to the tenant, but
  the account is still keyed by `(issuer, subject)`, so an existing local account is never claimed by
  email. A domain can belong to only one tenant.
- **Broker.** Put Keycloak, Auth0, or Entra External ID in front of Google Workspace, authenticate
  users with Google there, and have the broker emit `tenant: <slug>`. OpsPilot then talks to the
  broker as a normal OIDC provider.

If a broker is used, apply the broker's own checklist and record which upstream provider
authenticated the user in the audit trail.

## Test matrix per provider

Run these against staging with a real provider account before enabling SSO for users. Record the
result and the date in `docs/evidence/`.

| Check | Expected |
| --- | --- |
| Start sign-in, complete provider login | SPA receives a session; `/auth/me` shows the right tenant and roles. |
| Decode the ID token | `iss`, `aud`, `email`, `email_verified`, and `tenant` all match expectations. |
| Provider account with a different `tenant` claim | Rejected with `tenant_mismatch`; audit event recorded. |
| Provider without a claim, verified email in the configured domain | Accepted into that tenant; account keyed by `(issuer, subject)`. |
| Provider without a claim, email in another domain or unverified | Rejected with `tenant_mismatch` or `unverified_email`. |
| Provider without a claim, `hd` disagrees with the configured domain | Rejected with `tenant_mismatch`. |
| Unverified email | Rejected with `unverified_email`. |
| Replay the callback URL | Rejected with `invalid_state`. |
| Replay the SPA exchange code | Rejected; no second session. |
| Unknown identity in `LINK_ONLY` | Rejected with `link_required`. |
| Existing local account with the same email under `AUTO_PROVISION` | Rejected with `link_required`; no merge. |
| Link an account from **Security**, then sign in through the provider | Works; `auth.oidc.link` and `auth.oidc.login` audited. |
| Unlink from **Security** | Link disappears; `auth.oidc.unlink` audited; a provider sign-in is then rejected with `link_required` in `LINK_ONLY`. |
| Unlink the last federated administrator while passwords are disabled | Refused with a 400. |
| Disable password login before any federated sign-in | Refused with a 400. |
| Disable password login after an administrator signs in through the provider | Allowed and audited. |
| Provider outage | Password login still works unless an administrator disabled it; a disabled tenant follows the break-glass runbook. |
| Key rotation | New `kid` fetched from JWKS; no restart required. |

## Known gaps

- The email-domain fallback handles one domain per tenant. Users from consumer or shared domains
  cannot be routed this way and need a `tenant` claim.
- HTTP Basic client authentication is not implemented; only `client_secret_post`.
- No SAML, no IdP-initiated sign-in, no back-channel or front-channel logout propagation.
- No automated group-to-role mapping; the tenant default role and manual role changes are used.
- No production provider, customer tenant, or external authentication review has been completed.
