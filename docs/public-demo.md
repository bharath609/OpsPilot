# Public demo on a local workstation

OpsPilot's zero-cost public demo keeps the workload on this workstation and publishes it through a
free outbound tunnel. There are two supported paths:

1. **Tailscale Funnel** — a stable `https://<machine>.<tailnet>.ts.net` URL. Recommended.
2. **Cloudflare quick tunnel** — a disposable `https://<random>.trycloudflare.com` URL. Fallback.

Both are demos, not production. There is no SLA, WAF, managed database, or real identity provider.
Treat every account and all data as public.

## Stable URL with Tailscale Funnel (recommended)

Tailscale Funnel keeps the same hostname across restarts, needs no domain, and does not require
visitors to install Tailscale. The free Personal plan is sufficient, but it is licensed for
non-commercial use.

### One-time setup

1. Install Tailscale from <https://tailscale.com/download/windows> and sign in.
2. Run this once and open the printed URL to enable Funnel on the tailnet:

   ```powershell
   & 'C:\Program Files\Tailscale\tailscale.exe' up --hostname opspilot-demo
   ```

3. Publish the local LoadBalancer and register the stable origin:

   ```powershell
   powershell -NoProfile -ExecutionPolicy Bypass -File .\scripts\stable-demo.ps1
   ```

The script enables `https://<machine>.<tailnet>.ts.net -> http://localhost:80`, adds the origin to
`OPSPILOT_ALLOWED_ORIGINS`, restarts the API only when the origin changed, and health-checks the
public URL. The hostname stays the same while the machine and tailnet names stay the same.

### Daily use

After a reboot, start Docker Desktop and run the script again:

```powershell
docker desktop start
powershell -NoProfile -ExecutionPolicy Bypass -File .\scripts\stable-demo.ps1
```

Tailscale starts with Windows, but Docker Desktop and the Kubernetes pods do not. The script fails
with a clear message if either is not ready.

### Disable the public URL

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File .\scripts\stable-demo.ps1 -Disable
```

This turns Funnel off without touching the local deployment at `http://localhost`.

## Temporary URL with a Cloudflare quick tunnel

Use this only when Tailscale is unavailable. The hostname changes every time the tunnel restarts.

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File .\scripts\public-demo.ps1
```

Force a new hostname with `-NewTunnel`. The script reuses a running tunnel when possible and adds
the generated origin to the API allow-list.

## Demo credentials

| Tenant | Account | Role | Password |
| --- | --- | --- | --- |
| `acme` | `admin@acme.test` | Administrator | `Passw0rd!` |
| `acme` | `lead@acme.test` | Team lead | `Passw0rd!` |
| `acme` | `agent@acme.test` | Agent | `Passw0rd!` |
| `acme` | `employee@acme.test` | Employee | `Passw0rd!` |
| `acme` | `approver@acme.test` | CAB approver | `Passw0rd!` |
| `globex` | `admin@globex.test` | Administrator | `Passw0rd!` |

These credentials are displayed on the sign-in page on purpose. Anyone with the URL can sign in,
including as an administrator, and can change demo tickets, users, and tenant settings. That is
acceptable only because the data is synthetic and disposable.

**Never load real customer data, real email addresses, or real credentials into this environment.**

## Implications

- Both tunnels are outbound-only; no router port forwarding is required.
- TLS terminates at Tailscale or Cloudflare. The last hop to the local LoadBalancer is plain HTTP.
- The app runs its local profile (`postgres,json`) with demo seeding enabled.
- Sleep, shutdown, VPN changes, or stopping Docker Desktop takes the demo offline.
- The URL is unauthenticated and unguessable, but it is not private. Do not rely on obscurity.
- Re-applying `platform/k8s/docker-desktop.yaml` resets `OPSPILOT_ALLOWED_ORIGINS` to localhost;
  re-run the stable or quick tunnel script afterward.

## Stop or reset

Take the public URL down without deleting the local deployment:

```powershell
# Tailscale
powershell -NoProfile -ExecutionPolicy Bypass -File .\scripts\stable-demo.ps1 -Disable

# Cloudflare quick tunnel
Stop-Process -Id (Get-Content .\logs\cloudflared.pid) -Force
```

Disable the API for everyone until it is restarted:

```powershell
kubectl -n opspilot scale deploy/opspilot-api --replicas=0
kubectl -n opspilot scale deploy/opspilot-api --replicas=2
```

Restore the synthetic data from the dump created before exposing the demo:

```powershell
docker cp .\logs\opspilot-demo.dump opspilot-local-db:/tmp/opspilot-demo.dump
docker exec opspilot-local-db pg_restore -U opspilot -d opspilot --clean --if-exists /tmp/opspilot-demo.dump
```

The dump is intentionally not committed; it lives under `logs/`, which is ignored.

## When this is no longer enough

Public tunnels are for short-lived reviews and portfolio demos. Move to the production path in
`platform/k8s/README.md` when you need a stable custom domain, real user accounts, TLS you control,
WAF, backups, or any availability commitment.
