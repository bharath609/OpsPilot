# Loads the project-local JDK 21 and Maven toolchain into the current shell.
$root = Split-Path -Parent $PSScriptRoot
$jdk = Get-ChildItem "$root\.tools\jdk" -Directory | Select-Object -First 1
$mvn = Get-ChildItem "$root\.tools\maven" -Directory | Select-Object -First 1
if (-not $jdk -or -not $mvn) {
  throw "Run scripts/bootstrap-toolchain.ps1 first."
}
$env:JAVA_HOME = $jdk.FullName
$env:PATH = "$($jdk.FullName)\bin;$($mvn.FullName)\bin;$env:PATH"
Write-Host "JAVA_HOME=$env:JAVA_HOME"
