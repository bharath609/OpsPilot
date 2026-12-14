# Threat model

Scope: the OpsPilot API, SPA, and the data stores they use. This is a lightweight STRIDE-style
model for a portfolio-grade reference implementation, not a formal audit.

## Assets

| Asset | Why it matters |
| --- | --- |
| Tenant data (tickets, assets, changes, articles) | Confidential business and personal data |
| Credentials and refresh tokens | Account takeover if leaked |
| Audit trail | Integrity evidence; tampering undermines investigations |
| SLA and approval records | Contractual and governance obligations |
| Access tokens / signing key | Forgeable sessions if compromised |
| Outbox events | Integration integrity |

## Trust boundaries

```
Browser (untrusted) ──HTTPS──▶ Edge/ingress proxy (TLS) ──HTTP──▶ API (trusted) ──JDBC──▶ Database (trusted)
                                                                          │
                                                                          └──optional──▶ Kafka (external)
```

- The browser is untrusted. All authorization is enforced server-side.
- The edge proxy applies TLS, per-IP quotas, and size limits; it does not inspect request content.
- The database is trusted but protected by credentials and network isolation.
- Kafka, if enabled, is outside the transaction boundary and receives at-least-once events.

## Principal threats and mitigations

| Threat | STRIDE | Mitigation | Residual risk |
| --- | --- | --- | --- |
| Cross-tenant data access | Information disclosure | Tenant from JWT only; tenant-qualified queries; 404 on cross-tenant ids; integration tests | A missed predicate in new code; add RLS/filters |
| Stolen bearer token | Spoofing | 15-minute TTL; `HttpOnly` refresh cookie; TLS at the edge | Token valid until expiry; no denylist |
| Refresh-token replay | Spoofing | Random 256-bit tokens, hashed at rest, rotated and revoked on use; reuse revokes the user's remaining token family | Replay detection is only as good as the stored hash lookup; alarms are log-based |
| Credential stuffing | Spoofing | Argon2id, generic error messages, persistent account lockout, per-source login/refresh/MFA rate limits shared through Redis when configured, optional TOTP second factor, tenant-wide enforcement | Redis outage falls back to per-instance counters; enrollment bootstrap still depends on the password; add edge bot protection |
| Authenticator loss | Availability | Ten single-use, SHA-256-hashed recovery codes per enrollment; disabling MFA needs the password and a valid factor | A user who loses both the authenticator and recovery codes needs an administrator reset |
| Privilege escalation | Elevation of privilege | Server-side permission checks; roles fixed by seed/admin; ADMIN implicit `*` | Admin compromise is total for the tenant |
| XSS stealing tokens | Information disclosure | Access token in `sessionStorage`; refresh cookie unreadable by JS; React escapes rendered text | Any XSS can act as the user while the tab is open |
| CSRF on refresh/logout | Tampering | `SameSite=Strict`, narrow cookie path, CORS allowlist, explicit Origin guard, and a double-submit CSRF token | A compromised same-origin script can read the CSRF cookie |
| SQL injection | Tampering | JPA/parameterized queries; no string-built SQL from input | Low |
| Audit tampering | Repudiation | SHA-256 chain with previous-hash linkage; append-only writes | A DB administrator can rewrite the whole chain; anchor hashes externally |
| Event loss / duplication | Tampering / DoS | Transactional outbox; at-least-once delivery; a database lease keeps one active relay; consumers must be idempotent | A failover can replay a published batch, so duplicates are still possible |
| Enumeration via errors | Information disclosure | Uniform 404 for cross-tenant resources; no stack traces; generic auth errors | Timing differences are possible |
| Resource exhaustion | Denial of service | Bounded page sizes, validation, per-source auth rate limits, and edge per-IP request/connection quotas with a 2 MB body and 8 KB header limit | Edge quotas are per address on one proxy; no signature-based WAF; a distributed flood needs upstream DDoS protection |
| Sensitive data in logs | Information disclosure | Structured logs avoid passwords/tokens; only correlation ids | Review new log statements |

## Security controls in this build

- Argon2id password hashing and SHA-256 refresh-token hashing.
- JWT signature validation, issuer check, expiry check.
- Tenant and current-user context cleared in a `finally` block.
- Permission checks in services, not only in controllers or the UI.
- CORS allowlist with credentials for the refresh cookie, plus an Origin guard on refresh/logout.
- Double-submit CSRF token required for refresh/logout; the token rotates with the refresh cookie.
- Persistent failed-login counters with temporary lockout and per-source auth rate limits, optionally
  shared through Redis with a local fallback.
- Optional per-user TOTP (RFC 6238, SHA-1, six digits, 30-second step, ±1 step skew) with a
  short-lived single-use challenge bound to the account. Secrets are stored on the user row;
  recovery codes are SHA-256 hashes and are spent on use.
- Refresh-token family revocation on replay.
- OIDC authorization-code + PKCE federation with explicit account linking by `(issuer, subject)`
  (ADR 0008) and a five-minute step-up confirmation for sensitive admin actions.
- CSP, HSTS, `X-Frame-Options: DENY`, referrer policy, and permissions policy headers; the edge adds
  HSTS, framing, and content-type headers too.
- Edge proxy with TLS 1.2/1.3, per-IP request and connection quotas, and body/header limits
  (`platform/edge`, drill in `docs/evidence/ws2-edge.md`).
- Problem details without stack traces; Actuator exposes health probes, info, and Prometheus.
- Business and HTTP metrics for outbox lag, SLA states, and request health.
- Optimistic locking to prevent lost updates.
- Idempotency keys for unsafe requests.
- Audit hash chain and correlation ids.

## Out of scope / not implemented

- Production identity-provider onboarding (Entra ID, Okta, Google Workspace) and an external
  authentication review. OIDC/SSO and step-up are implemented and tested against local Keycloak;
  no customer provider has been onboarded.
- Signature-based WAF rules, bot protection, and reputation feeds. The edge proxy has quotas and
  size limits but no request-inspection rules.
- Secrets management/vault; the JWT secret is an environment variable with a dev default. The
  `prod` profile refuses to start with that default.
- Encryption at rest and field-level encryption. The TOTP secret is not encrypted at rest; protect
  the database accordingly.
- Malware scanning for attachments (attachments are not implemented).
- Formal penetration testing and fuzzing.
- Load, failover, and dynamic security testing. CI builds and scans the container; the k6 script
  is a starting point, not a capacity certification.

## Pre-production checklist

1. Replace `OPSPILOT_JWT_SECRET` with a high-entropy secret from a secret manager. The `prod`
   profile refuses to start with the development default or a secret under 32 bytes.
2. Terminate TLS at the ingress or edge with a real certificate and set
   `OPSPILOT_COOKIE_SECURE=true`.
3. Keep the edge quotas and size limits, and add bot protection and WAF rules at the gateway; keep
   the built-in Redis-backed auth limiter as a second layer.
4. Disable the demo seed (`OPSPILOT_SEED=false`).
5. Use a least-privilege database user and restrict network access.
6. Scrape `/actuator/prometheus`, restrict it to the monitoring network, and add alert rules.
7. Configure log retention and alert on repeated `401`/`403`, rate-limit `429`s, and `409` spikes.
8. Anchor audit hashes to external immutable storage.
9. Keep dependency and container scanning enabled in CI and review findings. The Boot 4 migration
   cleared the Spring MVC 6.2 advisories; re-scan the exact image digest you deploy and track new
   findings. JJWT still carries Jackson 2 on the classpath, pinned to the patched 2.21.9 line.
