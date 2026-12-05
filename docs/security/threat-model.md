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
| Refresh-token replay | Spoofing | Random 256-bit tokens, hashed at rest, rotated and revoked on use; reuse revokes the user's remaining token family | Replay detection is only as good as the stored hash lookup; alarms are log-based |
| Credential stuffing | Spoofing | Argon2id, generic error messages, persistent account lockout, per-source login/refresh rate limits | Limiter is per instance; distributed deployments need a gateway/shared limiter |
| Privilege escalation | Elevation of privilege | Server-side permission checks; roles fixed by seed/admin; ADMIN implicit `*` | Admin compromise is total for the tenant |
| XSS stealing tokens | Information disclosure | Access token in `sessionStorage`; refresh cookie unreadable by JS; React escapes rendered text | Any XSS can act as the user while the tab is open |
| CSRF on refresh/logout | Tampering | `SameSite=Strict`, narrow cookie path, CORS allowlist, explicit Origin guard | Add a full CSRF-token scheme before broad internet exposure |
| SQL injection | Tampering | JPA/parameterized queries; no string-built SQL from input | Low |
| Audit tampering | Repudiation | SHA-256 chain with previous-hash linkage; append-only writes | A DB administrator can rewrite the whole chain; anchor hashes externally |
| Event loss / duplication | Tampering / DoS | Transactional outbox; at-least-once delivery; consumers must be idempotent | Relay is single-writer today |
| Enumeration via errors | Information disclosure | Uniform 404 for cross-tenant resources; no stack traces; generic auth errors | Timing differences are possible |
| Resource exhaustion | Denial of service | Bounded page sizes, validation, per-source auth rate limits | No general API quotas or WAF |
| Sensitive data in logs | Information disclosure | Structured logs avoid passwords/tokens; only correlation ids | Review new log statements |

## Security controls in this build

- Argon2id password hashing and SHA-256 refresh-token hashing.
- JWT signature validation, issuer check, expiry check.
- Tenant and current-user context cleared in a `finally` block.
- Permission checks in services, not only in controllers or the UI.
- CORS allowlist with credentials for the refresh cookie, plus an Origin guard on refresh/logout.
- Persistent failed-login counters with temporary lockout and per-source auth rate limits.
- Refresh-token family revocation on replay.
- CSP, HSTS, `X-Frame-Options: DENY`, referrer policy, and permissions policy headers.
- Problem details without stack traces; Actuator exposes health probes, info, and Prometheus.
- Business and HTTP metrics for outbox lag, SLA states, and request health.
- Optimistic locking to prevent lost updates.
- Idempotency keys for unsafe requests.
- Audit hash chain and correlation ids.

## Out of scope / not implemented

- OIDC/SSO, MFA, step-up authentication.
- Distributed rate limiting, bot protection, WAF, and general API quotas.
- Secrets management/vault; the JWT secret is an environment variable with a dev default.
- Encryption at rest and field-level encryption.
- Malware scanning for attachments (attachments are not implemented).
- Full CSRF-token scheme and reverse-proxy policy tuning.
- Load, failover, and penetration testing. CI builds and scans the container but does not run a
  dynamic security scanner.

## Pre-production checklist

1. Replace `OPSPILOT_JWT_SECRET` with a high-entropy secret from a secret manager.
2. Terminate TLS and set `OPSPILOT_COOKIE_SECURE=true`.
3. Put the API behind a gateway with distributed rate limits, request size limits, and WAF rules.
4. Disable the demo seed (`OPSPILOT_SEED=false`).
5. Use a least-privilege database user and restrict network access.
6. Scrape `/actuator/prometheus`, restrict it to the monitoring network, and add alert rules.
7. Configure log retention and alert on repeated `401`/`403`, rate-limit `429`s, and `409` spikes.
8. Anchor audit hashes to external immutable storage.
9. Keep dependency and container scanning enabled in CI and review findings. The current image
   is clean apart from two Spring MVC 6.2.19 advisories whose only fix is Spring 7 / Boot 4;
   those affected XSLT/SSE view paths are not used, but plan the Boot 4 migration before
   internet-facing deployment.
