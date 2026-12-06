param(
    [string]$Namespace = "opspilot",
    [string]$Deployment = "opspilot-api",
    [int]$TimeoutSeconds = 300
)

$ErrorActionPreference = "Stop"
if (-not (Get-Command kubectl -ErrorAction SilentlyContinue)) {
    throw "kubectl is not on PATH"
}

Write-Host "Current rollout history for $Namespace/$Deployment:"
kubectl -n $Namespace rollout history "deploy/$Deployment"
if ($LASTEXITCODE -ne 0) {
    throw "Could not read rollout history"
}

Write-Host "Rolling back one revision..."
kubectl -n $Namespace rollout undo "deploy/$Deployment"
if ($LASTEXITCODE -ne 0) {
    throw "Rollback failed"
}

kubectl -n $Namespace rollout status "deploy/$Deployment" --timeout="$($TimeoutSeconds)s"
if ($LASTEXITCODE -ne 0) {
    throw "Rollback did not become healthy within $TimeoutSeconds seconds"
}

kubectl -n $Namespace get pods -l app.kubernetes.io/name=opspilot -o wide
Write-Host "Verify /actuator/health/readiness and a login before closing the incident."
