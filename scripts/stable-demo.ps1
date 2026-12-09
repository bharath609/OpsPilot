param(
    [switch]$Disable
)

# Publishes the local OpsPilot LoadBalancer through Tailscale Funnel and adds the
# stable https://<machine>.<tailnet>.ts.net origin to the API allow-list.
#
# Funnel is free for personal, non-commercial use. It keeps the same hostname
# across restarts (as long as the machine and tailnet names do not change), but
# the workstation, Docker Desktop, and Tailscale must all be running.

$ErrorActionPreference = 'Stop'

$namespace = 'opspilot'
$configMap = 'opspilot-config'
$deployment = 'opspilot-api'
$repoRoot = Split-Path -Parent $PSScriptRoot
$logsDir = Join-Path $repoRoot 'logs'
$tailscale = 'C:\Program Files\Tailscale\tailscale.exe'

if (-not (Test-Path $tailscale)) {
    throw 'Tailscale is not installed. Install it from https://tailscale.com/download/windows, sign in, then re-run this script.'
}

if (-not (Get-Command kubectl -ErrorAction SilentlyContinue)) {
    throw 'kubectl is not on PATH. Enable Kubernetes in Docker Desktop and open a new shell.'
}

kubectl config use-context docker-desktop | Out-Null
$nodes = kubectl get nodes --no-headers 2>$null
if ($LASTEXITCODE -ne 0 -or -not $nodes) {
    throw 'Docker Desktop Kubernetes is not reachable. Start Docker Desktop and wait for the docker-desktop context.'
}

$statusJson = & $tailscale status --json 2>$null
if ($LASTEXITCODE -ne 0 -or -not $statusJson) {
    throw 'Tailscale is not running or not signed in. Open Tailscale, sign in, then re-run this script.'
}
$status = $statusJson | ConvertFrom-Json
$dnsName = $status.Self.DNSName
if (-not $dnsName) {
    throw 'Tailscale has no DNS name yet. Sign in with an account that has MagicDNS enabled, then re-run.'
}
$dnsName = $dnsName.TrimEnd('.')
$url = "https://$dnsName"

if ($Disable) {
    & $tailscale funnel --https=443 off
    Write-Host "Funnel disabled. $url is no longer public."
    exit 0
}

Write-Host "Enabling Tailscale Funnel for $url -> http://localhost:80 ..."
& $tailscale funnel --bg 80
if ($LASTEXITCODE -ne 0) {
    throw 'tailscale funnel failed. If the tailnet has Funnel disabled, enable it in the Tailscale admin console and retry.'
}

$funnelStatus = & $tailscale funnel status 2>&1
if ($LASTEXITCODE -ne 0) {
    throw "Could not read funnel status: $funnelStatus"
}

New-Item -ItemType Directory -Force -Path $logsDir | Out-Null

$current = kubectl -n $namespace get configmap $configMap -o jsonpath='{.data.OPSPILOT_ALLOWED_ORIGINS}'
$origins = @($current -split ',' | ForEach-Object { $_.Trim() } | Where-Object { $_ })
$changed = $false
foreach ($origin in @('http://localhost', $url)) {
    if ($origins -notcontains $origin) { $origins += $origin; $changed = $true }
}
if ($changed) {
    $patch = @{ data = @{ OPSPILOT_ALLOWED_ORIGINS = ($origins -join ',') } } | ConvertTo-Json -Compress
    $patchFile = Join-Path $logsDir 'allowed-origins-patch.json'
    Set-Content -Path $patchFile -Value $patch -Encoding UTF8
    kubectl -n $namespace patch configmap $configMap --type merge --patch-file $patchFile | Out-Null
    Write-Host 'Restarting the API to apply the stable origin...'
    kubectl -n $namespace rollout restart "deploy/$deployment" | Out-Null
    kubectl -n $namespace rollout status "deploy/$deployment" --timeout=300s
}
else {
    Write-Host 'The stable public origin is already configured.'
}

$healthy = $false
for ($i = 0; $i -lt 60; $i++) {
    $code = curl.exe -s -m 10 -o NUL -w '%{http_code}' "$url/actuator/health" 2>$null
    if ($code -eq '200') { $healthy = $true; break }
    Start-Sleep -Seconds 2
}
if (-not $healthy) {
    throw "Funnel is configured but $url/actuator/health did not return 200. Check 'tailscale funnel status' and the API pods."
}

Write-Host ''
Write-Host "OpsPilot public demo: $url" -ForegroundColor Green
Write-Host 'Demo tenant: acme   Accounts: admin@acme.test, lead@acme.test, agent@acme.test, employee@acme.test'
Write-Host 'Password:   Passw0rd!'
Write-Host ''
Write-Host 'This is a public, disposable demo: shared credentials, demo data, no SLA, no WAF.' -ForegroundColor Yellow
Write-Host 'Disable it with: .\scripts\stable-demo.ps1 -Disable'
