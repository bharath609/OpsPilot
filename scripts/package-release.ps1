# Builds a public release bundle: runnable jar, zip, and SHA-256 checksums.
# Usage: powershell -File scripts/package-release.ps1 [-Version 0.1.0] [-SkipTests]
[CmdletBinding()]
param(
    [string]$Version = "0.1.0",
    [switch]$SkipTests
)

$ErrorActionPreference = "Stop"
$root = Split-Path -Parent $PSScriptRoot
Set-Location $root

if (Test-Path ".tools\jdk") {
    . (Join-Path $PSScriptRoot "env.ps1")
}

Write-Host "Building the SPA..."
Push-Location "apps\web"
try {
    npm ci --no-audit --no-fund
    if ($LASTEXITCODE -ne 0) { throw "npm ci failed" }
    npm run build
    if ($LASTEXITCODE -ne 0) { throw "npm run build failed" }
}
finally {
    Pop-Location
}

$static = Join-Path $root "apps\api\src\main\resources\static"
if (Test-Path $static) { Remove-Item $static -Recurse -Force }
New-Item -ItemType Directory -Path $static -Force | Out-Null
Copy-Item "apps\web\dist\*" $static -Recurse -Force

Write-Host "Packaging the API jar..."
$mvnArgs = @("-B")
if ($SkipTests) { $mvnArgs += "-DskipTests" }
$mvnArgs += "package"
& mvn @mvnArgs
if ($LASTEXITCODE -ne 0) { throw "Maven package failed" }

$jar = Join-Path $root "apps\api\target\opspilot-api-$Version.jar"
if (-not (Test-Path $jar)) { throw "Expected jar not found: $jar" }

$releaseRoot = Join-Path $root "target\release"
$stage = Join-Path $releaseRoot "opspilot-$Version"
if (Test-Path $stage) { Remove-Item $stage -Recurse -Force }
New-Item -ItemType Directory -Path (Join-Path $stage "docs") -Force | Out-Null

Copy-Item $jar (Join-Path $stage "opspilot.jar")
Copy-Item "LICENSE", "README.md" $stage
Copy-Item "docs\download.md" (Join-Path $stage "RUNNING.md")
if (Test-Path "docs\project-report.pdf") {
    Copy-Item "docs\project-report.pdf" (Join-Path $stage "docs")
}

$zip = Join-Path $releaseRoot "opspilot-$Version.zip"
if (Test-Path $zip) { Remove-Item $zip -Force }
Add-Type -AssemblyName System.IO.Compression.FileSystem
[System.IO.Compression.ZipFile]::CreateFromDirectory($stage, $zip)

$standalone = Join-Path $releaseRoot "opspilot-$Version.jar"
Copy-Item $jar $standalone -Force

$checksums = foreach ($file in @($standalone, $zip)) {
    $hash = (Get-FileHash $file -Algorithm SHA256).Hash.ToLowerInvariant()
    "$hash  $(Split-Path $file -Leaf)"
}
$checksums | Set-Content (Join-Path $releaseRoot "SHA256SUMS") -Encoding ascii

Get-Item $zip, $standalone | Select-Object FullName, Length
Get-Content (Join-Path $releaseRoot "SHA256SUMS")
Write-Host "Release artifacts are in $releaseRoot"
