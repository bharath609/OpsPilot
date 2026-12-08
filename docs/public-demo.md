# Public demo on a local workstation

This is the zero-cost way to show OpsPilot from a phone or another network: the local Docker
Desktop Kubernetes deployment stays private, and a free Cloudflare quick tunnel publishes it over
HTTPS while the workstation is running.

It is a demo, not production. There is no SLA, no WAF, no managed database, and no real identity
provider. Treat every account and all data as public.

## Prerequisites

- Docker Desktop is running with **Kubernetes enabled** (`docker-desktop` context).
- The `opspilot` namespace is deployed and the API pods are ready:

  ```powershell
  kubectl -n opspilot get pods
  ```

- `.tools\cloudflared.exe` is either present or downloaded by the script on first use.
- Port `80` is served by the `opspilot-api` LoadBalancer service.

## Start or refresh the tunnel

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File .\scripts\public-demo.ps1
```

The script:

1. Reuses a running quick tunnel when one exists, otherwise starts `cloudflared`.
2. Extracts the `https://<random>.trycloudflare.com` URL.
3. Adds that origin to `OPSPILOT_ALLOWED_ORIGINS` in the `opspilot-config` ConfigMap.
4. Restarts the API only when the origin changed and waits for the rollout.
5. Checks `/actuator/health` through the public URL and prints the login details.

Force a fresh hostname with:

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File .\scripts\public-demo.ps1 -NewTunnel
```

Quick-tunnel URLs are disposable. Every new tunnel gets a new hostname, and the old URL stops
working immediately. Re-run the script after a restart and share the new URL.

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

## Implications of the quick tunnel

- Cloudflare terminates TLS and forwards the request to `http://localhost:80`. Traffic between
  the workstation and Cloudflare is encrypted; the last hop is local.
- The app runs its local profile (`postgres,json`) over plain HTTP, with demo seeding enabled.
- The tunnel is outbound-only; no router port forwarding is required.
- Only one workstation and one process serve the demo. Sleep, shutdown, VPN changes, or stopping
  Docker Desktop takes it offline.
- The URL is unauthenticated and unguessable, but it is not private. Do not rely on obscurity.

## Stop or reset

Take the public URL down without deleting the local deployment:

```powershell
Stop-Process -Id (Get-Content .\logs\cloudflared.pid) -Force
```

Disable the API for everyone until the tunnel is restarted:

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

Public quick tunnels are for short-lived reviews and portfolio demos. Move to the production path in
`platform/k8s/README.md` when you need a stable hostname, real user accounts, TLS you control, WAF,
backups, or any availability commitment.
