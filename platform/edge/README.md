# Edge proxy (local staging)

nginx in front of the OpsPilot API for the local staging stack. It terminates TLS, applies per-IP
quotas and size limits, and returns stable problem+json errors. Compose runs it under the optional
`edge` profile.

This is a reverse proxy with limits, not a WAF. There is no ModSecurity CRS, request-body
inspection, bot detection, or reputation feed.

## Topology

```
browser ──https://localhost:8443──▶ nginx (edge) ──http://api:8080──▶ OpsPilot API
browser ──http://localhost:8088───▶ nginx (edge) ──308──▶ https://localhost:8443
```

The API is still reachable directly on `127.0.0.1:8080` for local debugging. The edge is the
intended entry point.

## Limits

| Scope | Limit |
| --- | --- |
| `/api/v1/auth/` requests | 5 r/s per IP, burst 10 |
| All other requests | 50 r/s per IP, burst 100 |
| `/api/v1/auth/` connections | 20 per IP |
| All other connections | 50 per IP |
| Request body | 2 MB |
| Header line | 8 KB (`large_client_header_buffers 4 8k`) |
| Body/header read time | 10 s |
| Keep-alive | 30 s, 100 requests |

Rejections:

| Status | `code` | Cause |
| --- | --- | --- |
| 400 | `edge_bad_request` | Malformed request or oversized header |
| 413 | `payload_too_large` | Body above 2 MB |
| 429 | `rate_limited` | Per-IP request quota (also used by the app's own limiter) |
| 503 | `connection_limited` | Per-IP concurrent-connection quota |

HSTS (`max-age=31536000; includeSubDomains`), `X-Content-Type-Options: nosniff`,
`X-Frame-Options: DENY`, and `Referrer-Policy: no-referrer` are set here. `server_tokens off` hides
the nginx version.

## Certificate

`platform/edge/certs/` is gitignored. Generate a self-signed certificate for local use:

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File .\scripts\edge-cert.ps1
```

The certificate has `CN=localhost` and SANs `DNS:localhost, IP:127.0.0.1`, valid for 365 days.
Install `edge.crt` in the local trust store if a browser should open the edge without a warning.
For a real deployment, replace the mount with a certificate from your CA or an ACME client; do not
reuse the self-signed fixture.

## Run

```powershell
docker compose -f platform/docker/compose.yaml --profile edge up -d --build
python scripts\edge-drill.py
docker compose -f platform/docker/compose.yaml --profile edge logs edge
```

The drill checks TLS 1.2/1.3, the redirect, HSTS and hardening headers, the 413/400/429/503 paths,
and a normal login plus incident creation through the proxy.

## Changing the config

Edit `default.conf.template`, then `docker compose ... restart edge`. The official nginx image
substitutes `${EDGE_UPSTREAM}` on start; other `$variables` are nginx variables and are left alone.

Validate without starting:

```powershell
docker run --rm -e EDGE_UPSTREAM=host.docker.internal:8080 `
  -v "$((Get-Location).Path)\platform\edge\default.conf.template:/etc/nginx/templates/default.conf.template:ro" `
  -v "$((Get-Location).Path)\platform\edge\certs:/etc/nginx/certs:ro" `
  nginx:1.30.9-alpine nginx -t
```

## Trusting forwarded headers

The compose API sets `OPSPILOT_TRUST_FORWARDED_HEADERS=true` and `OPSPILOT_ALLOWED_ORIGINS` includes
`https://localhost:8443`. The proxy always overwrites `X-Forwarded-For` with the client address.

Do not enable `OPSPILOT_TRUST_FORWARDED_HEADERS` when clients can reach the API directly and set
that header themselves. In a Kubernetes deployment the ingress controller must be the only path to
the service, and the header must be set there.
