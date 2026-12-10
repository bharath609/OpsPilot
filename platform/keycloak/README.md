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

The API does **not** accept OIDC logins yet. The current increment provides the decision record and
a reproducible provider so the application flow, tests, and provider checklist can be developed
against a real authorization server. When the API endpoints land, they will use:

- authorization code + PKCE (`S256`),
- the `tenant` ID-token claim for tenant mapping,
- `(issuer, subject)` for account linking,
- OpsPilot-issued access and refresh tokens after federation.

## Production notes

The local realm is a development fixture, not a production configuration. A real deployment must:

- use HTTPS and a non-development client secret from a secret manager,
- restrict redirect URIs to the exact production callback,
- require MFA or conditional access in the IdP,
- map roles explicitly rather than trusting arbitrary realm roles,
- define a break-glass local administrator,
- test key rotation, clock skew, and provider outage behaviour.
