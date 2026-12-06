param(
    [switch]$SkipTlsCheck
)

# Validates the environment of a production deployment before it is rolled out.
# It does not contact the target cluster, database, or Redis; it catches the
# configuration mistakes that make OpsPilot refuse to start or fall back to an
# unsafe local mode. Run it in the same shell that will start the API or create
# the Kubernetes secret.

$ErrorActionPreference = 'Stop'
$failures = New-Object System.Collections.Generic.List[string]
$warnings = New-Object System.Collections.Generic.List[string]

function EnvValue([string]$name) {
    $value = [Environment]::GetEnvironmentVariable($name)
    if ([string]::IsNullOrWhiteSpace($value)) { return $null }
    return $value.Trim()
}

function Require([string]$name) {
    $value = EnvValue $name
    if (-not $value) { $failures.Add("$name is required") }
    return $value
}

function FailIf([bool]$condition, [string]$message) {
    if ($condition) { $failures.Add($message) }
}

function Show([string]$value, [string]$fallback) {
    if ([string]::IsNullOrWhiteSpace($value)) { return $fallback }
    return $value
}

$dbUrl = Require 'OPSPILOT_DB_URL'
$dbUser = Require 'OPSPILOT_DB_USER'
$dbPassword = Require 'OPSPILOT_DB_PASSWORD'
$jwtSecret = Require 'OPSPILOT_JWT_SECRET'
$origins = Require 'OPSPILOT_ALLOWED_ORIGINS'

$cookieSecure = EnvValue 'OPSPILOT_COOKIE_SECURE'
$seed = EnvValue 'OPSPILOT_SEED'
$rateStore = EnvValue 'OPSPILOT_RATE_LIMIT_STORE'
$redisPassword = EnvValue 'OPSPILOT_REDIS_PASSWORD'
$profiles = EnvValue 'SPRING_PROFILES_ACTIVE'

if ($dbUrl) {
    FailIf($dbUrl -match 'jdbc:h2:') 'OPSPILOT_DB_URL must not point at H2'
    FailIf($dbUrl -notmatch '^jdbc:postgresql:') 'OPSPILOT_DB_URL must be a PostgreSQL JDBC URL'
}
if ($jwtSecret) {
    FailIf($jwtSecret.Length -lt 32) 'OPSPILOT_JWT_SECRET must be at least 32 characters'
    foreach ($marker in @('change-me', 'change_me', 'local-development', 'localhost')) {
        FailIf($jwtSecret.ToLowerInvariant().Contains($marker)) "OPSPILOT_JWT_SECRET contains '$marker'"
    }
}
if ($cookieSecure -ne 'true') { $failures.Add('OPSPILOT_COOKIE_SECURE must be true behind HTTPS') }
if ($seed -ne 'false') { $failures.Add('OPSPILOT_SEED must be false in production') }
if ($origins) {
    FailIf($origins -match '(?i)localhost|127\.0\.0\.1|http://') 'OPSPILOT_ALLOWED_ORIGINS must contain only HTTPS public origins'
}
if ($profiles -and $profiles -notmatch '(^|,)prod(,|$)') {
    $warnings.Add("SPRING_PROFILES_ACTIVE does not include prod ($profiles)")
}
if ($rateStore -ne 'redis') {
    $warnings.Add('OPSPILOT_RATE_LIMIT_STORE is not redis; per-instance counters are weaker across replicas')
}
if ($rateStore -eq 'redis' -and -not $redisPassword) {
    $warnings.Add('OPSPILOT_REDIS_PASSWORD is empty; confirm the Redis endpoint is adequately protected')
}

$poolSize = EnvValue 'OPSPILOT_DB_POOL_SIZE'
if ($poolSize -and ($poolSize -notmatch '^\d+$' -or [int]$poolSize -lt 2 -or [int]$poolSize -gt 50)) {
    $failures.Add('OPSPILOT_DB_POOL_SIZE must be an integer between 2 and 50')
}

$mfaIssuer = EnvValue 'OPSPILOT_MFA_ISSUER'
if ($mfaIssuer -and $mfaIssuer.Length -gt 64) { $warnings.Add('OPSPILOT_MFA_ISSUER is unusually long') }

if (-not $SkipTlsCheck -and $origins) {
    $warnings.Add('TLS/DNS was not checked. Confirm the ingress certificate and the public host before cutover.')
}

Write-Host ''
Write-Host 'OpsPilot production preflight'
Write-Host '-----------------------------'
Write-Host ("DB URL        : {0}" -f (Show $dbUrl '<missing>'))
Write-Host ("DB user       : {0}" -f (Show $dbUser '<missing>'))
Write-Host ("DB pool size  : {0}" -f (Show $poolSize '10 (default)'))
Write-Host ("Profiles      : {0}" -f (Show $profiles '<unset>'))
Write-Host ("Allowed origin: {0}" -f (Show $origins '<missing>'))
Write-Host ("Seed          : {0}" -f (Show $seed '<default>'))
Write-Host ("Cookie secure : {0}" -f (Show $cookieSecure '<default>'))
Write-Host ("Rate store    : {0}" -f (Show $rateStore 'memory (default)'))
Write-Host ("MFA issuer    : {0}" -f (Show $mfaIssuer 'OpsPilot (default)'))
Write-Host ''

if ($warnings.Count -gt 0) {
    Write-Host 'Warnings:'
    $warnings | ForEach-Object { Write-Host "  - $_" }
    Write-Host ''
}

if ($failures.Count -gt 0) {
    Write-Host 'FAILED:'
    $failures | ForEach-Object { Write-Host "  - $_" }
    exit 1
}

Write-Host 'PASS: the environment is safe for the prod profile.'
Write-Host ''
Write-Host 'Still required outside this repository:'
Write-Host '  [ ] Real secrets held by a secret manager (External Secrets template provided)'
Write-Host '  [ ] TLS certificate, DNS, and ingress host verified'
Write-Host '  [ ] PostgreSQL backup schedule and a tested restore/PITR drill'
Write-Host '  [ ] Managed Redis or an accepted per-instance fallback decision'
Write-Host '  [ ] Prometheus scraping every replica and alerts routed to a real receiver'
Write-Host '  [ ] Staging load test and a rehearsal of scripts/rollback.ps1'
Write-Host '  [ ] Image pinned by digest in the deployed manifest'
