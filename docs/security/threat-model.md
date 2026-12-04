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
Browser (untrusted) ──HTTPS──▶ API (trusted) ──JDBC──▶ Database (trusted)
                                      │
                                      └──optional──▶ Kafka (external)
```

- The browser is untrusted. All authorization is enforced server-side.
- The database is trusted but protected by credentials and network isolation.
- Kafka, if enabled, is outside the transaction boundary and receives at-least-once events.

## Principal threats and mitigations

| Threat | STRIDE | Mitigation | Residual risk |
| --- | --- | --- | --- |
| Cross-tenant data access | Information disclosure | Tenant from JWT only; tenant-qualified queries; 404 on cross-tenant ids; integration tests | A missed predicate in new code; add RLS/filters |
| Stolen bearer token | Spoofing | 15-minute TTL; `HttpOnly` refresh cookie; TLS recommended | Token valid until expiry; no denylist |
| Refresh-token replay | Spoofing | Random 256-bit tokens, hashed at rest, rotated and revoked on use | No family-wide reuse detection |
| Credential stuffing | Spoofing | Argon2id, generic error messages | No rate limiting or lockout yet |
| Privilege escalation | Elevation of privilege | Server-side permission checks; roles fixed by seed/admin; ADMIN implicit `*` | Admin compromise is total for the tenant |
| XSS stealing tokens | Information disclosure | Access token in `sessionStorage`; refresh cookie unreadable by JS; React escapes rendered text | Any XSS can act as the user while the tab is open |
| CSRF on refresh/logout | Tampering | `SameSite=Strict`, narrow cookie path, CORS allowlist | Add CSRF tokens before broad internet exposure |
| SQL injection | Tampering | JPA/parameterized queries; no string-built SQL from input | Low |
| Audit tampering | Repudiation | SHA-256 chain with previous-hash linkage; append-only writes | A DB administrator can rewrite the whole chain; anchor hashes externally |
| Event loss / duplication | Tampering / DoS | Transactional outbox; at-least-once delivery; consumers must be idempotent | Relay is single-writer today |
| Enumeration via errors | Information disclosure | Uniform 404 for cross-tenant resources; no stack traces; generic auth errors | Timing differences are possible |
| Resource exhaustion | Denial of service | Bounded page sizes and request validation | No rate limiting or quotas |
| Sensitive data in logs | Information disclosure | Structured logs avoid passwords/tokens; only correlation ids | Review new log statements |

## Security controls in this build

- Argon2id password hashing and SHA-256 refresh-token hashing.
- JWT signature validation, issuer check, expiry check.
- Tenant and current-user context cleared in a `finally` block.
- Permission checks in services, not only in controllers or the UI.
- CORS allowlist with credentials for the refresh cookie.
- Problem details without stack traces; Actuator limited to `health` and `info`.
- Optimistic locking to prevent lost updates.
- Idempotency keys for unsafe requests.
- Audit hash chain and correlation ids.

## Out of scope / not implemented

- OIDC/SSO, MFA, step-up authentication.
- Rate limiting, bot protection, WAF.
- Secrets management/vault; the JWT secret is an environment variable with a dev default.
- Encryption at rest and field-level encryption.
- Malware scanning for attachments (attachments are not implemented).
- Full CSRF token scheme, CSP headers, and security headers in a reverse proxy.
- Penetration testing and dependency scanning beyond CI build/test.

## Pre-production checklist

1. Replace `OPSPILOT_JWT_SECRET` with a high-entropy secret from a secret manager.
2. Terminate TLS and set `OPSPILOT_COOKIE_SECURE=true`.
3. Put the API behind a gateway with rate limits, request size limits, and security headers.
4. Disable the demo seed (`OPSPILOT_SEED=false`).
5. Use a least-privilege database user and restrict network access.
6. Configure log retention and alert on repeated `401`/`403` and `409` spikes.
7. Anchor audit hashes to external immutable storage.
8. Add dependency and container scanning to CI.
