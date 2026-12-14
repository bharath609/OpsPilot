# Generates a self-signed certificate for the local edge proxy.
#
# The key is never committed. This certificate is not trusted by a browser or
# the operating system; install the generated edge.crt into the local trust
# store if you want a trusted padlock for local testing.
param(
    [string]$OutDir = (Join-Path $PSScriptRoot '..\platform\edge\certs')
)

$ErrorActionPreference = 'Stop'

$openssl = (Get-Command openssl -ErrorAction SilentlyContinue | Select-Object -First 1).Source
if (-not $openssl) {
    $gitOpenSsl = 'C:\Program Files\Git\usr\bin\openssl.exe'
    if (Test-Path $gitOpenSsl) {
        $openssl = $gitOpenSsl
    }
}
if (-not $openssl) {
    throw 'openssl was not found. Install OpenSSL or Git for Windows, or provide edge.crt and edge.key yourself.'
}

New-Item -ItemType Directory -Force -Path $OutDir | Out-Null
$crt = Join-Path $OutDir 'edge.crt'
$key = Join-Path $OutDir 'edge.key'

& $openssl req -x509 -newkey rsa:2048 -sha256 -days 365 -nodes `
    -keyout $key -out $crt `
    -subj '/CN=localhost' `
    -addext 'subjectAltName=DNS:localhost,IP:127.0.0.1'
if ($LASTEXITCODE -ne 0) {
    throw "openssl failed with exit code $LASTEXITCODE"
}

Write-Host "Wrote $crt and $key"
Write-Host 'The certificate is self-signed. Trust edge.crt locally if a browser should accept it without a warning.'
