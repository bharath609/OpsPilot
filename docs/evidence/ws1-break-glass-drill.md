# WS1 evidence — break-glass recovery with the identity provider offline

Recorded: 2026-12-11 · production-readiness WS1 · relates to
[ADR 0008](../adr/0008-oidc-identity-federation.md) and
[`runbook.md`](../runbook.md#identity-provider-outage-break-glass)

This records a drill of the documented recovery path, not a production incident. It uses the local
Keycloak fixture and a disposable PostgreSQL database. Nothing here claims a customer environment
has been tested.

## Scenario

Tenant `acme` has one administrator with a linked federated identity and has completed a federated
sign-in, so local passwords are disabled. The identity provider then becomes unavailable. Nobody can
sign in. The operator follows the runbook: confirm the outage, re-enable local passwords for that one
tenant in the database, recover with the existing administrator password, and restore the policy
once the provider returns.

## Environment

| Item | Value |
| --- | --- |
| Application | `opspilot-api-0.1.0.jar` built from this tree |
| Jar size / SHA-256 | 118,369,425 bytes / `95e6dfbb4f003434d88be0f2e199e8a1eeb431360b667b2fa75fe0f38095560b` |
| Database | PostgreSQL 16 container `opspilot-local-db`, port `55433`, database `breakglass` |
| Identity provider | Keycloak 26.0 container `opspilot-keycloak-keycloak-1` |
| Issuer | `http://127.0.0.1:8081/realms/opspilot` |
| Tenant / user | `acme` / `admin@acme.test` |
| Drill script | `scripts/break-glass-drill.py` |

Application environment:

```powershell
$env:OPSPILOT_DB_URL = "jdbc:postgresql://localhost:55433/breakglass"
$env:OPSPILOT_DB_USER = "opspilot"
$env:OPSPILOT_DB_PASSWORD = "<from the local container>"
$env:OPSPILOT_DB_DRIVER = "org.postgresql.Driver"
$env:OPSPILOT_OIDC_ENABLED = "true"
$env:OPSPILOT_OIDC_ISSUER = "http://127.0.0.1:8081/realms/opspilot"
$env:OPSPILOT_OIDC_CLIENT_ID = "opspilot-api"
$env:OPSPILOT_OIDC_CLIENT_SECRET = "dev-only-opspilot-oidc-secret"
$env:OPSPILOT_OIDC_REDIRECT_URI = "http://localhost:8080/api/v1/auth/oidc/callback"
java -jar apps/api/target/opspilot-api-0.1.0.jar
```

## Recorded output

```text
1. baseline    password sign-in while the provider is up
2. policy      acme uses LINK_ONLY; passwords still on
3. link        attaching the provider identity
   linked      account is already linked; continuing
4. sso         proving one federated sign-in
   login       submitting credentials for admin@acme.test
5. lockout     disabling local passwords now that SSO is proven
   verified    password login returns 401
6. outage      stopping the provider container opspilot-keycloak-keycloak-1
   verified    provider is offline and password login is still refused
7. break-glass operator re-enables local passwords in the database
   sql         UPDATE tenant SET password_login_enabled = TRUE WHERE slug = 'acme';
   result      UPDATE 1
8. recover     password sign-in works again without the provider
   session     admin@acme.test in tenant acme (roles: ADMIN)
9. restore     starting the provider container opspilot-keycloak-keycloak-1
10. verify     SSO works again, then passwords are disabled again
   provider    existing provider session reused
11. audit       auth.oidc.link, auth.oidc.login, tenant.sso_policy recorded

PASS: a provider outage was recovered by re-enabling local passwords, then the tenant returned to password-less SSO.
```

## What this proves

- A password-less tenant is genuinely locked out while the provider is offline; there is no hidden
  password path around the policy.
- `update tenant set password_login_enabled = true where slug = ...` restores local access without
  editing users, hashes, or roles, and affects only the named tenant.
- After recovery the administrator signs in with the existing password, and `/auth/me` returns the
  correct tenant and roles.
- When the provider returns, federated sign-in works again and the tenant can be returned to
  `passwordLoginEnabled=false` through the normal API.
- The policy change, link, and federated sign-in appear in the audit trail.

## What this does not prove

- Recovery by an operator without database access; the runbook deliberately requires it.
- A real incident timeline, paging, or multi-person approval.
- Provider-side session revocation, key rotation, or partial outages that still answer discovery.
- That the drill's database edit is audited by the application; it is not, so the runbook requires
  the operator to record it in the incident.

## Repeating the drill

```powershell
docker exec opspilot-local-db psql -U opspilot -d postgres -c "DROP DATABASE IF EXISTS breakglass;" -c "CREATE DATABASE breakglass;"
# start the jar against breakglass with OIDC enabled and the local Keycloak running
python scripts/break-glass-drill.py --database breakglass
```

The script stops and starts the Keycloak container. Point `--idp-container` and `--db-container` at
different names if the local fixture is renamed. Never run it against the public demo.
