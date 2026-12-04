# Downloads a portable Temurin JDK 21 and Maven 3.9.x into .tools (gitignored).
$ErrorActionPreference = "Stop"
$ProgressPreference = "SilentlyContinue"
$root = Split-Path -Parent $PSScriptRoot
$tools = Join-Path $root ".tools"
New-Item -ItemType Directory -Force -Path $tools | Out-Null

if (-not (Test-Path "$tools\jdk")) {
  Write-Host "Downloading Temurin JDK 21..."
  Invoke-WebRequest -UseBasicParsing -Uri "https://api.adoptium.net/v3/binary/latest/21/ga/windows/x64/jdk/hotspot/normal/eclipse?project=jdk" -OutFile "$tools\jdk21.zip"
  Expand-Archive -Path "$tools\jdk21.zip" -DestinationPath "$tools\jdk" -Force
}

if (-not (Test-Path "$tools\maven")) {
  Write-Host "Downloading Maven 3.9.16..."
  Invoke-WebRequest -UseBasicParsing -Uri "https://dlcdn.apache.org/maven/maven-3/3.9.16/binaries/apache-maven-3.9.16-bin.zip" -OutFile "$tools\maven.zip"
  Expand-Archive -Path "$tools\maven.zip" -DestinationPath "$tools\maven" -Force
}

Write-Host "Toolchain ready. Run: . .\scripts\env.ps1"
