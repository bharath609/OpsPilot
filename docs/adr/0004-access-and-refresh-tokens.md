# ADR 0004 — Short-lived access tokens plus rotating refresh cookies

- **Status:** Accepted
- **Date:** 2026-12-03
- **Deciders:** OpsPilot engineering

## Context

The SPA needs authenticated API calls without exposing long-lived credentials to JavaScript.
The application must work locally over HTTP and behind HTTPS in deployment. Enterprise SSO is
a future requirement, but the first release uses local credentials.

## Decision

- Passwords are hashed with **Argon2id**.
- Successful login returns a **JWT access token** (15 minutes by default) containing subject,
  tenant, roles, and issuer, signed with HMAC-SHA.
- A **random 256-bit refresh token** is delivered in an `HttpOnly`, `SameSite=Strict` cookie
  scoped to `/api/v1/auth`; `Secure` is enabled via configuration behind HTTPS.
- Refresh tokens are stored only as SHA-256 hashes and are **rotated on every refresh**; the
  previous token is revoked. Reuse of a revoked token revokes the user's remaining active tokens.
  Logout revokes the current token and clears the cookie.
- Refresh and logout require a **double-submit CSRF token**: a random `opspilot_csrf` cookie plus a
  matching `X-CSRF-Token` header. The token rotates on refresh and is cleared on logout.
- The SPA keeps the access token in `sessionStorage`, not `localStorage`, and silently refreshes
  once on `401`.
- The API validates the JWT on every request and derives tenant/principal from claims only.

## Consequences

**Positive**
- Refresh credentials are inaccessible to JavaScript (XSS cannot read the cookie).
- Short access-token lifetime limits the blast radius of a leaked bearer token.
- Rotation detects replay of an old refresh token (the token is already revoked).
- Stateless request authorization scales horizontally.

**Negative**
- `SameSite=Strict` means cross-site frontends cannot use the cookie flow without redesign.
- No token revocation list for access tokens; a stolen access token remains valid until expiry.
- No MFA, device binding, or step-up authentication yet.
- CSRF protection combines `SameSite=Strict`, the narrow refresh-cookie path, CORS, an origin
  guard, and a double-submit token. The CSRF cookie is readable by the SPA by design; it is not a
  bearer credential.

## Future work

- OIDC authorization-code + PKCE with an external IdP.
- MFA/TOTP and recovery codes.
- Alerting on refresh-token reuse and repeated lockouts.
- Optional token denylist for high-risk actions.

## Status update (2026-12)

MFA/TOTP with SHA-256-hashed recovery codes is implemented as an optional per-user second factor,
with tenant-wide enforcement. The password step for an MFA-enabled account now returns a five-minute
single-use challenge instead of tokens; a tenant that requires MFA issues an enrollment challenge to
accounts without a factor. The access/refresh cookie design above is unchanged once the challenge is
verified. OIDC, device binding, step-up authentication, and an access-token denylist remain future
work.
