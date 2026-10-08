param([switch]$Connected)

$ErrorActionPreference = 'Stop'
$workspace = Split-Path -Parent $PSScriptRoot
Push-Location $workspace
try {
    $tasks = @(':core:test', ':app:testDebugUnitTest', ':app:lintDebug')
    if ($Connected) { $tasks += ':app:connectedDebugAndroidTest' }
    & .\gradlew.bat @tasks
    if ($LASTEXITCODE -ne 0) { throw "Gradle failed with exit code $LASTEXITCODE" }
} finally {
    Pop-Location
}
