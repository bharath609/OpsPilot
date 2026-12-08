# API guide

Base URL: `http://localhost:8080/api/v1` · OpenAPI: `/v3/api-docs` · Swagger UI:
`/swagger-ui.html`

All request and response bodies are JSON unless noted. Authenticated endpoints require:

```http
Authorization: Bearer <accessToken>
```

The tenant is always taken from the token. You cannot select a tenant in a request body or
query parameter.

## Authentication

### Login

```http
POST /auth/login
Content-Type: application/json

{
  "tenantSlug": "acme",
  "email": "agent@acme.test",
  "password": "Passw0rd!"
}
```

```json
{
  "accessToken": "eyJhbGciOiJIUzI1NiJ9...",
  "expiresIn": 900,
  "user": {
    "id": "…",
    "tenantId": "…",
    "tenantSlug": "acme",
    "tenantName": "Acme Industries",
    "email": "agent@acme.test",
    "displayName": "Avery Agent",
    "roles": ["AGENT"],
    "permissions": ["ticket:read", "ticket:assign", "…"]
  },
  "mfaRequired": false,
  "mfaEnrollmentRequired": false
}
```

The response also sets `opspilot_rt`, an `HttpOnly`, `SameSite=Strict` refresh cookie scoped to
`/api/v1/auth`.

### MFA

MFA is optional per user and can be required tenant-wide. When a user has it enabled, the password
step does not issue tokens:

```json
{
  "expiresIn": 0,
  "mfaRequired": true,
  "mfaToken": "Pq8m…"
}
```

Complete the login within the challenge TTL (5 minutes by default):

```http
POST /auth/mfa/verify
Content-Type: application/json

{
  "mfaToken": "Pq8m…",
  "code": "123456"
}
```

A six-digit authenticator code or a one-time recovery code is accepted. The response is the same
shape as a normal login and sets the refresh cookie and CSRF token. A challenge allows five failed
attempts before it is invalidated.

Enrollment is only available to an authenticated session:

```http
GET  /auth/mfa/status      # { enabled, pending, enrolledAt }
POST /auth/mfa/enroll      # { secret, otpauthUri }; MFA stays inactive until activated
POST /auth/mfa/activate    # { code } -> { recoveryCodes: ["ABCDE-23456", …] }
POST /auth/mfa/disable     # { password, code } -> 204; revokes all refresh tokens
```

Add the secret or the `otpauth://` URI to any TOTP authenticator app. Recovery codes are shown only
once and stored as SHA-256 hashes. Use a longer `code` such as `ABCDE-23456` to spend a recovery
code. Disabling MFA requires the password and a valid factor and revokes refresh tokens; it is
rejected while the tenant policy requires MFA.

### Tenant-wide MFA enforcement

When an administrator enables the tenant policy, accounts without MFA receive an enrollment
challenge instead of an access token:

```json
{
  "expiresIn": 0,
  "mfaEnrollmentRequired": true,
  "mfaToken": "Pq8m…"
}
```

The enrollment endpoints are public (the caller holds only the short-lived challenge) and are rate
limited like the other credential endpoints:

```http
POST /auth/mfa/enroll/start
{ "mfaToken": "Pq8m…" }
-> { "secret": "…", "otpauthUri": "otpauth://totp/…" }

POST /auth/mfa/enroll/complete
{ "mfaToken": "Pq8m…", "code": "123456" }
-> normal login response plus "recoveryCodes": ["ABCDE-23456", …]
```

Completion activates the factor, sets the refresh cookie, issues CSRF, and returns the access token.
The policy is toggled with `PUT /tenant/mfa-policy`; the administrator must already have MFA active
before enabling it, and disabling user-level MFA is blocked while the policy is on.

### Refresh and logout

```http
POST /auth/refresh        # requires the opspilot_rt cookie; rotates it
POST /auth/logout         # revokes the refresh token and clears the cookie
GET  /auth/csrf           # issues a CSRF token for an existing browser session
GET  /auth/me             # current principal and effective permissions
```

Refresh and logout require both the `opspilot_csrf` cookie and a matching `X-CSRF-Token` header;
login and `/auth/csrf` set the cookie. Refresh rotates the CSRF token, so clients must read the new
cookie after a successful refresh. The endpoints also reject an unexpected `Origin` header.
Reusing an already-rotated refresh token revokes the user's remaining active tokens, so the client
must log in again. Five failed logins lock the account temporarily by default, and login, refresh,
and MFA verification calls are rate limited per client source (shared through Redis when
configured).

## Errors — RFC 9457

Errors use `application/problem+json`:

```json
{
  "type": "about:blank",
  "title": "Conflict",
  "status": 409,
  "detail": "Ticket was modified by another user",
  "code": "conflict",
  "correlationId": "0f8b4c1e…"
}
```

| Status | Typical `code` | Meaning |
| --- | --- | --- |
| 400 | `bad_request` / `validation_failed` | Malformed or invalid input |
| 401 | `unauthorized` | Missing/expired token or bad credentials |
| 403 | `forbidden` | Authenticated but lacking permission |
| 404 | `not_found` | Missing resource **or** cross-tenant id |
| 409 | `conflict` | Stale version, duplicate, or illegal transition |
| 429 | `rate_limited` | Authentication rate limit; honor `Retry-After` |
| 500 | `internal_error` | Unexpected failure; correlate with logs |

## Pagination

Ticket and audit lists use cursor pagination:

```json
{
  "items": [ … ],
  "nextCursor": "b3BhcXVlLWN1cnNvcg"
}
```

Pass `cursor=<nextCursor>` (tickets) or `before=<instant>` (audit) to fetch the next page.
Ticket `limit` is bounded to 100.

## Tickets

### Create an incident

```http
POST /incidents
Content-Type: application/json

{
  "summary": "Checkout latency spike",
  "description": "Checkout requests are timing out for all customers.",
  "impact": "HIGH",
  "urgency": "HIGH"
}
```

Response is `200 OK` with `ETag: "0"`. Priority is derived (`P1` here); an SLA clock is created.

### Create a service request

```http
POST /service-requests
Content-Type: application/json

{
  "summary": "New starter laptop",
  "description": "Please provision a laptop for the new starter.",
  "impact": "LOW",
  "urgency": "MEDIUM",
  "catalogItemId": "<catalog item uuid>"
}
```

### List and filter

```http
GET /tickets?status=IN_PROGRESS&priority=P2&search=vpn&mine=false&limit=25&cursor=…
```

Supported filters: `status`, `kind`, `priority`, `assigneeId`, `teamId`, `search`, `mine`.
Employees automatically see only their own tickets.

### Get, assign, transition, resolve

```http
GET  /tickets/{id}
POST /tickets/{id}/assignments
POST /tickets/{id}/transitions
POST /tickets/{id}/resolve
POST /incidents/{id}/major-incident
```

Assignment:

```http
POST /tickets/{id}/assignments
If-Match: "1"
Content-Type: application/json

{ "assigneeId": "<user uuid>", "teamId": null }
```

Transition:

```http
POST /tickets/{id}/transitions
If-Match: "2"
Content-Type: application/json

{ "status": "IN_PROGRESS", "note": "Started investigation" }
```

Resolution:

```http
POST /tickets/{id}/resolve
If-Match: "3"
Content-Type: application/json

{ "note": "Root cause fixed and verified" }
```

A stale `If-Match` returns `409 conflict`. Omit `If-Match` only if you deliberately want the
last-write-wins fallback.

### Comments

```http
POST /tickets/{id}/comments
Content-Type: application/json

{ "body": "We have applied the workaround.", "visibility": "REQUESTER" }
```

`visibility` is `REQUESTER` (default) or `INTERNAL` (agent/lead only).

## Service catalogue

```http
GET  /request-catalog
POST /request-catalog    # requires catalog:manage
```

```json
{ "code": "LAPTOP", "name": "Standard laptop", "description": "…", "category": "Hardware" }
```

## SLA

```http
GET  /sla-policies
POST /sla-policies              # sla:manage
PUT  /sla-policies/{id}         # sla:manage
GET  /sla-calendars
GET  /sla/clocks?limit=100
GET  /sla/stats
GET  /tickets/{id}/sla
```

Policy creation:

```json
{
  "name": "P2 - High priority",
  "kind": "ANY",
  "priority": "P2",
  "responseMinutes": 30,
  "resolutionMinutes": 240,
  "calendarId": "<calendar uuid>"
}
```

`kind` is `ANY`, `INCIDENT`, or `SERVICE_REQUEST`.

## Reports

```http
GET /reports/dashboard
GET /reports/sla
GET /reports/sla/export        # text/csv attachment
```

The dashboard returns tenant-wide stats for users with `report:read`, and only the caller's
tickets and unread count for employees.

## Assets and changes

```http
GET   /assets
POST  /assets
PATCH /assets/{id}
GET   /asset-models
POST  /asset-models
GET   /changes
POST  /changes
GET   /changes/{id}
POST  /changes/{id}/submit
POST  /changes/{id}/approvals
POST  /changes/{id}/implement
```

Create a change (approvers must hold `APPROVER` or `ADMIN`):

```json
{
  "title": "Upgrade VPN gateway firmware",
  "description": "Security patch for the edge VPN gateways.",
  "risk": "HIGH",
  "scheduledStart": "2026-12-10T22:00:00Z",
  "scheduledEnd": "2026-12-11T02:00:00Z",
  "implementationPlan": "Drain node, apply firmware, verify tunnels.",
  "rollbackPlan": "Restore previous firmware image and reboot.",
  "approverIds": ["<approver uuid>"]
}
```

CAB decision:

```json
{ "decision": "APPROVED", "comment": "Window agreed with the business." }
```

## Knowledge

```http
GET  /knowledge/articles?includeDrafts=false
GET  /knowledge/articles/{id}
POST /knowledge/articles
PUT  /knowledge/articles/{id}
POST /knowledge/articles/{id}/publish
POST /knowledge/articles/{id}/archive
GET  /knowledge/articles/{id}/revisions
```

`includeDrafts=true` requires an internal role. Publishing and archiving require
`knowledge:publish`.

## Audit

```http
GET /audit-events?limit=50&before=2026-12-03T20:00:00Z
```

Requires `audit:read`. Each event includes `beforeHash`, `afterHash`, `prevHash`, `hash`, and
`correlationId`.

## Notifications

```http
GET  /notifications?limit=25
GET  /notifications/unread-count
POST /notifications/{id}/read
```

Notifications are always scoped to the calling user.

## Administration

```http
GET  /users
POST /users                    # ADMIN only
POST /users/{id}/mfa/reset     # ADMIN only; clears TOTP and recovery codes, revokes refresh tokens
GET  /teams
POST /teams                    # team:manage
GET  /teams/{id}/members
POST /teams/{id}/members       # team:manage
GET  /tenant
PUT  /tenant/mfa-policy        # ADMIN only; { requireMfa: true|false }
```

`GET /users` includes `mfaEnabled` so the administration UI can show second-factor state and offer
the reset action. The reset is recorded in the audit trail as `user.mfa.reset`.

`PUT /tenant/mfa-policy` sets tenant-wide MFA enforcement and is audited as `tenant.mfa_policy`.
Enabling it requires the calling administrator to have MFA active; otherwise the request returns
`400`. Users without a factor are forced through enrollment at their next sign-in or refresh.

Create a user:

```json
{
  "email": "new.agent@acme.test",
  "displayName": "New Agent",
  "password": "a-strong-temporary-password",
  "roles": ["AGENT"]
}
```
