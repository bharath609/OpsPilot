param(
    [switch]$NewTunnel
)

# Starts (or reuses) a free Cloudflare quick tunnel to the local OpsPilot
# deployment and adds the public origin to the API's CORS allow-list.
#
# Quick tunnels are disposable: the public URL changes whenever cloudflared
# restarts, and it only works while this PC, Docker Desktop Kubernetes, and
# cloudflared are all running. For a stable hostname use a named Cloudflare
# tunnel or a real ingress in a paid environment.

$ErrorActionPreference = 'Stop'

$namespace = 'opspilot'
$configMap = 'opspilot-config'
$deployment = 'opspilot-api'
$repoRoot = Split-Path -Parent $PSScriptRoot
$logsDir = Join-Path $repoRoot 'logs'
$cloudflared = Join-Path $repoRoot '.tools\cloudflared.exe'
$pidFile = Join-Path $logsDir 'cloudflared.pid'
$outLog = Join-Path $logsDir 'cloudflared.out.log'
$errLog = Join-Path $logsDir 'cloudflared.err.log'

New-Item -ItemType Directory -Force -Path $logsDir | Out-Null

function Test-Command([string]$name) {
    return $null -ne (Get-Command $name -ErrorAction SilentlyContinue)
}

if (-not (Test-Command 'kubectl')) {
    throw 'kubectl is not on PATH. Enable Kubernetes in Docker Desktop and open a new shell.'
}

kubectl config use-context docker-desktop | Out-Null
$nodes = kubectl get nodes --no-headers 2>$null
if ($LASTEXITCODE -ne 0 -or -not $nodes) {
    throw 'Docker Desktop Kubernetes is not reachable. Start Docker Desktop and wait for the docker-desktop context.'
}

if (-not (Test-Path $cloudflared)) {
    Write-Host 'Downloading cloudflared...'
    curl.exe -L --fail --retry 3 -o $cloudflared 'https://github.com/cloudflare/cloudflared/releases/latest/download/cloudflared-windows-amd64.exe'
    if ($LASTEXITCODE -ne 0) { throw 'cloudflared download failed.' }
}

$url = $null
$runningPid = $null
if (Test-Path $pidFile) {
    $candidate = Get-Content $pidFile -ErrorAction SilentlyContinue | Select-Object -First 1
    if ($candidate -match '^\d+$') {
        $process = Get-Process -Id ([int]$candidate) -ErrorAction SilentlyContinue
        if ($process -and -not $NewTunnel) { $runningPid = $process.Id }
        elseif ($process) { Stop-Process -Id $process.Id -Force; Start-Sleep -Seconds 2 }
    }
}

if ($runningPid) {
    $text = (Get-Content $errLog -Raw -ErrorAction SilentlyContinue) + (Get-Content $outLog -Raw -ErrorAction SilentlyContinue)
    $match = [regex]::Match($text, 'https://[a-z0-9-]+\.trycloudflare\.com')
    if ($match.Success) {
        $url = $match.Value
        Write-Host "Reusing tunnel $url (pid $runningPid)."
    }
    else {
        Write-Host "Tunnel process $runningPid has no URL in its logs; restarting it."
        Stop-Process -Id $runningPid -Force -ErrorAction SilentlyContinue
        Start-Sleep -Seconds 2
    }
}

if (-not $url) {
    Write-Host 'Starting a new Cloudflare quick tunnel...'
    Remove-Item $outLog, $errLog -ErrorAction SilentlyContinue
    $process = Start-Process $cloudflared `
        -ArgumentList @('tunnel', '--url', 'http://localhost:80', '--no-autoupdate', '--protocol', 'http2') `
        -RedirectStandardOutput $outLog -RedirectStandardError $errLog `
        -PassThru -WindowStyle Hidden
    $process.Id | Set-Content $pidFile

    for ($i = 0; $i -lt 90; $i++) {
        Start-Sleep -Seconds 2
        $text = (Get-Content $errLog -Raw -ErrorAction SilentlyContinue) + (Get-Content $outLog -Raw -ErrorAction SilentlyContinue)
        $match = [regex]::Match($text, 'https://[a-z0-9-]+\.trycloudflare\.com')
        if ($match.Success) { $url = $match.Value; break }
        if ($process.HasExited) {
            Get-Content $errLog -Tail 20 -ErrorAction SilentlyContinue
            throw 'cloudflared exited before publishing a URL.'
        }
    }
    if (-not $url) { throw 'Timed out waiting for the Cloudflare quick tunnel URL.' }
    Write-Host "Tunnel started: $url (pid $($process.Id))."
}

$current = kubectl -n $namespace get configmap $configMap -o jsonpath='{.data.OPSPILOT_ALLOWED_ORIGINS}'
$origins = @($current -split ',' | ForEach-Object { $_.Trim() } | Where-Object { $_ })
if ($origins -notcontains $url) {
    $origins += $url
    $joined = ($origins -join ',')
    $patch = @{ data = @{ OPSPILOT_ALLOWED_ORIGINS = $joined } } | ConvertTo-Json -Compress
    $patchFile = Join-Path $logsDir 'allowed-origins-patch.json'
    Set-Content -Path $patchFile -Value $patch -Encoding UTF8
    kubectl -n $namespace patch configmap $configMap --type merge --patch-file $patchFile | Out-Null
    Write-Host 'Restarting the API to apply the new origin...'
    kubectl -n $namespace rollout restart "deploy/$deployment" | Out-Null
    kubectl -n $namespace rollout status "deploy/$deployment" --timeout=300s
}
else {
    Write-Host 'The public origin is already configured.'
}

$healthy = $false
for ($i = 0; $i -lt 60; $i++) {
    $code = curl.exe -s -m 10 -o NUL -w '%{http_code}' "$url/actuator/health" 2>$null
    if ($code -eq '200') { $healthy = $true; break }
    Start-Sleep -Seconds 2
}
if (-not $healthy) { throw "The tunnel is up but $url/actuator/health did not return 200." }

Write-Host ''
Write-Host "OpsPilot public demo: $url" -ForegroundColor Green
Write-Host 'Demo tenant: acme   Accounts: admin@acme.test, lead@acme.test, agent@acme.test, employee@acme.test'
Write-Host 'Password:   Passw0rd!'
Write-Host ''
Write-Host 'This is a public, disposable demo: shared credentials, demo data, no SLA, plain HTTP internally.' -ForegroundColor Yellow
Write-Host 'Stop it with: Stop-Process -Id (Get-Content logs\cloudflared.pid)'
