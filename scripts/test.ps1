param([switch]$Connected)

$ErrorActionPreference = 'Stop'
$workspace = Split-Path -Parent $PSScriptRoot
Push-Location $workspace
try {
    $tasks = @(':core:test', ':app:testDebugUnitTest', ':app:lintDebug')
    if ($Connected) {
        Write-Output 'Set ANDROID_SERIAL to the intended emulator serial before running connected tests'
        Write-Output 'On a fresh emulator, open a reader and acknowledge the Android fullscreen hint once through the real UI before running the connected reader suite'
        $tasks += ':app:connectedDebugAndroidTest'
    }
    & .\gradlew.bat @tasks
    if ($LASTEXITCODE -ne 0) { throw "Gradle failed with exit code $LASTEXITCODE" }
} finally {
    Pop-Location
}
