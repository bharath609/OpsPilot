# WS2 evidence - TLS edge proxy with quotas and size limits

Recorded: 2026-12-14. Relates to [`production-readiness.md`](../production-readiness.md) WS2 and the
M1/M2 exit criteria.

This records a local staging drill against the compose stack. It does not claim a customer
deployment, a public certificate, or a WAF. The proxy is a reverse proxy with quotas, not a
signature-based firewall.

## Control

`platform/edge/default.conf.template` puts nginx in front of the API. Compose runs it under the
optional `edge` profile together with PostgreSQL and the API image:

```
browser ──https://localhost:8443──▶ nginx ──http://api:8080──▶ OpsPilot API
browser ──http://localhost:8088───▶ nginx ──308──▶ https://localhost:8443
```

- TLS 1.2 and 1.3 only; HSTS (`max-age=31536000; includeSubDomains`), `nosniff`, `DENY` framing,
  and `no-referrer` are set at the edge. `server_tokens off`.
- Per-IP quotas: 5 r/s burst 10 for `/api/v1/auth/`, 50 r/s burst 100 elsewhere; 20/50 concurrent
  connections.
- 2 MB request body, 8 KB header line, 10 s body/header read timeouts, keep-alive 30 s / 100
  requests.
- Rejections are `application/problem+json` with stable codes: `payload_too_large` (413),
  `rate_limited` (429), `connection_limited` (503), `edge_bad_request` (400).
- The API trusts `X-Forwarded-For` only in this compose deployment
  (`OPSPILOT_TRUST_FORWARDED_HEADERS=true`) and is published on `127.0.0.1:8080` only, so audit and
  the application limiter see the caller instead of the proxy. The edge always overwrites the
  header.

## Environment

| Item | Value |
| --- | --- |
| Date | 2026-12-14 |
| Host | Windows workstation, Docker Desktop |
| Docker server | 29.10.1 |
| Python | 3.14.7 |
| API source | commit `eddffc3` (the WS2 change adds the proxy, drill, and docs) |
| API image | `sha256:ec6793430ae5e408fe35c28bcbbf258620eb712a3c45e1a877d4d27a239de79e` |
| Edge image | `nginx:1.30.9-alpine`, `sha256:83cc137be6094da4a311e2882a048eb15d463ff06250f4c05dd611d27468bdce` |
| Database | `postgres:16-alpine`, `sha256:81e77a4833487b8132fe4b00bedd39dc3f74b8641e387f19312a48f7de218c2e` |
| Data | default demo seed (tenants `acme` and `globex`) |

`docker compose -f platform/docker/compose.yaml --profile edge ps`:

```
NAME              IMAGE                 STATUS                   PORTS
opspilot-api-1    opspilot-api          Up 4 minutes (healthy)   127.0.0.1:8080->8080/tcp
opspilot-db-1     postgres:16-alpine    Up 4 minutes (healthy)   5432/tcp
opspilot-edge-1   nginx:1.30.9-alpine   Up 2 minutes (healthy)   0.0.0.0:8443->8443/tcp, 0.0.0.0:8088->8080/tcp
```

The edge health check calls `/actuator/health` through TLS with `wget --no-check-certificate`.

## Recorded run

```text
$ python scripts\edge-drill.py
Edge drill against https://localhost:8443 (origin https://localhost:8443)
Plain listener http://localhost:8088

PASS  HTTP to HTTPS redirect: status=308 location='https://localhost:8443/actuator/health'
PASS  TLS health: status=200
PASS  HSTS header: max-age=31536000; includeSubDomains
PASS  No server version: server='nginx'
PASS  Content-type nosniff: ['nosniff', 'nosniff']
PASS  Frame options: ['DENY', 'DENY']
PASS  TLS 1.2: handshake completed
PASS  TLS 1.3: handshake completed
PASS  SPA index through edge: status=200 content-type=text/html;charset=UTF-8
PASS  3 MB body rejected: status=413 code=payload_too_large detail='The request body exceeds the 2 MB edge limit.'
PASS  12 KB header rejected: status=400 code=edge_bad_request
PASS  Login through edge with allowed Origin: status=200
PASS  Refresh cookie is HttpOnly and SameSite=Strict: opspilot_rt=-GMOmw6SxTzfbPeY90f30bkVf7jIPWbopS14KVGxtTM
PASS  Create incident through edge: status=200
PASS  List tickets through edge: status=200
PASS  Auth burst limited: requests=60 edge_429=49 app_429=2 other=9
PASS  Edge 429 is problem+json: {"type": "about:blank", "title": "Too many requests", "status": 429, "code": "rate_limited", "detail": "The edge rate limit was exceeded; retry shortly."}
PASS  General API burst limited: requests=180 edge_429=56 ok=109
PASS  Concurrent connection limit: held=70 rejected_503=19

Summary: 19/19 checks passed
```

The duplicate header values (`nosniff`, `DENY`) are expected: the API sets its own security headers
and the edge adds them as defence in depth.

Interpretation of the burst lines: 49 of 60 rapid login attempts were rejected by the edge quota and
2 by the application's one-minute login limiter (10/minute); the other 9 reached the credential
check and returned `401`. For the general quota, 56 of 180 rapid health requests were rejected by
the edge and 109 succeeded. For the connection test, 70 requests were held open with incomplete
bodies; 19 were rejected with the `connection_limited` code, consistent with the 50-connection
per-IP limit.

## Defects found while recording

Both were found by the drill and fixed before the recorded run.

1. An oversized header returned nginx's plain-text `400` instead of problem+json. nginx reports the
   condition with internal code `494`, which `error_page 400` does not match. Added
   `error_page 494 = @bad_request;`; the check now sees
   `status=400 code=edge_bad_request`.
2. The drill read only the last `Set-Cookie` header, so it tested the CSRF cookie and reported a
   false failure. It now evaluates every `Set-Cookie` value and asserts that `opspilot_rt` is
   `HttpOnly` and `SameSite=Strict`.

The first compose build used `nginx:1.27-alpine`, an old mainline image. The pinned image is
`nginx:1.30.9-alpine`; every result above is from 1.30.9.

## Repeatability

The application keeps a fixed one-minute login window (10 attempts per source). The drill ends with
a 60-request burst, so a second run within the same minute gets `429` on the first login. The drill
waits 61 s and retries once; back-to-back runs therefore take about a minute longer but still pass.

## What this proves, and what it does not

Proven in this stack:

- TLS 1.2 and 1.3 terminate at the edge; plain HTTP redirects permanently to HTTPS.
- HSTS and the hardening headers are present; the nginx version is not advertised.
- A 3 MB body is rejected before the application sees it, with problem+json.
- A 12 KB header line is rejected, with problem+json.
- Per-IP request quotas reject bursts at the edge while normal traffic still succeeds.
- The per-IP connection quota rejects excess held connections.
- The SPA, login, incident creation, and ticket listing work through the proxy, and the refresh
  cookie keeps `HttpOnly`/`SameSite=Strict`.

Not proven / not implemented:

- No ModSecurity CRS, WAF rules, request-body inspection, bot detection, or reputation feed.
- No OWASP ZAP baseline or fuzzing; tracked in WS7.
- The certificate is self-signed for `localhost`; no public CA, DNS name, OCSP, or HSTS preload.
- Quotas are enforced per proxy instance and per source address. A distributed flood, or traffic
  spread across replicas, is not mitigated; that needs upstream DDoS protection and a shared store.
- IPv6 and HTTP/3 were not exercised.
- Limits are tuned for a demo, not derived from production traffic measurements.

## Reproduce

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File .\scripts\edge-cert.ps1
docker compose -f platform/docker/compose.yaml --profile edge up -d --build
# wait for /actuator/health to report UP on 127.0.0.1:8080
python scripts\edge-drill.py
docker compose -f platform/docker/compose.yaml --profile edge down
```

The certificate and key live in `platform/edge/certs/`, which is gitignored.
