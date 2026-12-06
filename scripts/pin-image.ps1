param(
    [Parameter(Mandatory = $true)]
    [string]$Image,
    [string]$Namespace = "opspilot",
    [string]$Deployment = "opspilot-api",
    [string]$Container = "api",
    [int]$TimeoutSeconds = 300
)

$ErrorActionPreference = "Stop"
if (-not (Get-Command docker -ErrorAction SilentlyContinue)) {
    throw "docker is not on PATH"
}
if (-not (Get-Command kubectl -ErrorAction SilentlyContinue)) {
    throw "kubectl is not on PATH"
}

$digest = (docker buildx imagetools inspect $Image --format '{{.Manifest.Digest}}').Trim()
if ($LASTEXITCODE -ne 0 -or [string]::IsNullOrWhiteSpace($digest)) {
    throw "Could not resolve an image digest for $Image"
}

$pinned = "$Image@$digest"
Write-Host "Pinned image: $pinned"
kubectl -n $Namespace set image "deploy/$Deployment" "$Container=$pinned"
if ($LASTEXITCODE -ne 0) {
    throw "kubectl set image failed"
}

kubectl -n $Namespace rollout status "deploy/$Deployment" --timeout="$($TimeoutSeconds)s"
if ($LASTEXITCODE -ne 0) {
    throw "Rollout did not become healthy within $TimeoutSeconds seconds"
}

Write-Host "Update the manifest with $pinned so the pin survives the next apply."
