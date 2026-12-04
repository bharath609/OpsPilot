# Builds the React SPA, embeds it in the Spring Boot jar, and packages the API.
# Usage (from the repository root):  .\scripts\build-all.ps1
$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot 'env.ps1')

$root = Split-Path -Parent $PSScriptRoot
$web = Join-Path $root 'apps\web'
$static = Join-Path $root 'apps\api\src\main\resources\static'

$pidFile = Join-Path $root 'logs\api.pid'
if (Test-Path $pidFile) {
    $apiPid = Get-Content $pidFile -ErrorAction SilentlyContinue
    if ($apiPid -and (Get-Process -Id $apiPid -ErrorAction SilentlyContinue)) {
        throw "OpsPilot API is running (PID $apiPid). Stop it before building so Maven can replace the jar: Stop-Process -Id $apiPid -Force"
    }
}

Push-Location $web
try {
    if (-not (Test-Path (Join-Path $web 'node_modules'))) {
        npm ci --no-audit --no-fund
    }
    npm run build
} finally {
    Pop-Location
}

if (Test-Path $static) {
    Remove-Item -Recurse -Force $static
}
New-Item -ItemType Directory -Path $static | Out-Null
Copy-Item -Recurse -Force (Join-Path $web 'dist\*') $static

Push-Location $root
try {
    mvn -B -DskipTests package
} finally {
    Pop-Location
}

Write-Host "Built apps/api/target/opspilot-api-0.1.0-SNAPSHOT.jar with the embedded SPA."
