param([switch]$Release)

$ErrorActionPreference = 'Stop'
$workspace = Split-Path -Parent $PSScriptRoot
Push-Location $workspace
try {
    $variant = if ($Release) { 'Release' } else { 'Debug' }
    & .\gradlew.bat ':core:test' ":app:assemble$variant" ":app:lint$variant"
    if ($LASTEXITCODE -ne 0) { throw "Gradle failed with exit code $LASTEXITCODE" }
    Write-Output "APK output: $workspace\app\build\outputs\apk"
} finally {
    Pop-Location
}
