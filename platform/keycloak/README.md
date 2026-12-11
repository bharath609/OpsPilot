# Local Keycloak identity provider

A disposable OpenID Connect provider for developing and testing OpsPilot SSO. This is part of
production-readiness workstream WS1; see [the plan](../production-readiness.md) and
[ADR 0008](../adr/0008-oidc-identity-federation.md).

> **Development only.** `start-dev` disables TLS requirements and stores data in an ephemeral
> database. The client secret and user passwords here are public test values. Never expose this
> stack to a network you do not control and never reuse these credentials.

## Start

```powershell
docker compose -f platform/keycloak/compose.yaml up -d
```

The realm is imported on first start:

| Setting | Value |
| --- | --- |
| Issuer | `http://localhost:8081/realms/opspilot` |
| Discovery | `http://localhost:8081/realms/opspilot/.well-known/openid-configuration` |
| Client id | `opspilot-api` |
| Client secret | `dev-only-opspilot-oidc-secret` |
| Redirect URI | `http://localhost:8080/api/v1/auth/oidc/callback` |
| Admin console | `http://localhost:8081/admin` (`admin` / `change-me`, override with `KEYCLOAK_ADMIN_PASSWORD`) |

Test users, both with password `Passw0rd!`:

| User | Tenant claim | Realm role |
| --- | --- | --- |
| `admin@acme.test` | `acme` | `ADMIN` |
| `admin@globex.test` | `globex` | `ADMIN` |

The `tenant` client mapper places the user attribute in the ID token, access token, and userinfo
response. Keycloak's standard `roles` scope exposes realm roles under `realm_access.roles`.

## Verify

```powershell
curl.exe -s http://localhost:8081/realms/opspilot/.well-known/openid-configuration
```

The document must report the issuer, authorization, token, JWKS, and userinfo endpoints. If the
realm is missing, check the container log:

```powershell
docker compose -f platform/keycloak/compose.yaml logs --no-color keycloak
```

## Stop and reset

```powershell
docker compose -f platform/keycloak/compose.yaml down -v
```

The next `up` re-imports the realm from `realm-opspilot.json`.

## Integration status

The API implements the authorization-code + PKCE flow against this realm. It uses discovery, the
provider JWKS, the `tenant` ID-token claim, and the `(issuer, subject)` pair for account linking, and
issues its own access and refresh tokens after federation. The flow is covered by
`OidcFlowIntegrationTest` (mock provider) and by the recorded walkthrough in
[`docs/evidence/ws1-oidc-walkthrough.md`](../../docs/evidence/ws1-oidc-walkthrough.md), which drives
this Keycloak realm end to end.

To run the walkthrough against a freshly built jar:

```powershell
$env:OPSPILOT_DB_URL = "jdbc:h2:mem:oidcwalk;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1"
$env:OPSPILOT_OIDC_ENABLED = "true"
$env:OPSPILOT_OIDC_ISSUER = "http://127.0.0.1:8081/realms/opspilot"
$env:OPSPILOT_OIDC_CLIENT_ID = "opspilot-api"
$env:OPSPILOT_OIDC_CLIENT_SECRET = "dev-only-opspilot-oidc-secret"
$env:OPSPILOT_OIDC_REDIRECT_URI = "http://localhost:8080/api/v1/auth/oidc/callback"
java -jar apps/api/target/opspilot-api-0.1.0.jar
```

Then, in another shell:

```powershell
python scripts/oidc-walkthrough.py --mode LINK_ONLY
```

The script signs in with the password, links `admin@acme.test` to the provider identity through the
authenticated link flow, switches `acme` to the requested federated mode, follows the Keycloak login
form, exchanges the single-use code, and verifies `/auth/me` and the audit trail. It then lists and
removes the link, confirms a federated sign-in is rejected with `link_required`, and links again so
the fixture is ready for a rerun.

## Production notes

The local realm is a development fixture, not a production configuration. A real deployment must:

- use HTTPS and a non-development client secret from a secret manager,
- restrict redirect URIs to the exact production callback,
- require MFA or conditional access in the IdP,
- map roles explicitly rather than trusting arbitrary realm roles,
- define a break-glass local administrator,
- test key rotation, clock skew, and provider outage behaviour.
