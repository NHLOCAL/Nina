#requires -Version 7.0
[CmdletBinding()]
param(
    [ValidatePattern('^emulator-[0-9]+$')][string]$Serial = 'emulator-5556',
    [ValidatePattern('^[A-Za-z0-9_.]+$')][string]$Package = 'org.nina.app',
    [string]$OutputDirectory,
    [string[]]$Scenario,
    [ValidateRange(250, 5000)][int]$SettleMilliseconds = 1000
)

$ErrorActionPreference = 'Stop'
$workspace = Split-Path -Parent $PSScriptRoot
if (-not $OutputDirectory) { $OutputDirectory = Join-Path $workspace 'artifacts/qa/sizes' }
$outputPath = [IO.Path]::GetFullPath($OutputDirectory)
$sdkPath = if ($env:ANDROID_HOME) { $env:ANDROID_HOME } else { Join-Path $env:LOCALAPPDATA 'Android/Sdk' }
$adbPath = Join-Path $sdkPath 'platform-tools/adb.exe'
if (-not (Test-Path -LiteralPath $adbPath)) { $adbPath = (Get-Command adb -ErrorAction Stop).Source }

function Invoke-Adb {
    param([string[]]$Arguments)
    $lines = & $adbPath '-s' $Serial @Arguments 2>&1
    $exitCode = $LASTEXITCODE
    if ($exitCode -ne 0) { throw "adb exited $exitCode`: $($lines -join ' ')" }
    return ($lines -join "`n").Trim()
}

function Read-Setting { param([string]$Name); Invoke-Adb @('shell', 'settings', 'get', 'system', $Name) }
function Restore-Setting {
    param([string]$Name, [string]$Value)
    if ($Value -eq 'null' -or [string]::IsNullOrWhiteSpace($Value)) {
        [void](Invoke-Adb @('shell', 'settings', 'delete', 'system', $Name))
    } else {
        [void](Invoke-Adb @('shell', 'settings', 'put', 'system', $Name, $Value))
    }
}

function Get-Bounds {
    param([System.Xml.XmlElement]$Node)
    if ($Node.GetAttribute('bounds') -notmatch '^\[([0-9]+),([0-9]+)\]\[([0-9]+),([0-9]+)\]$') { return $null }
    return [pscustomobject]@{ Left = [int]$Matches[1]; Top = [int]$Matches[2]; Right = [int]$Matches[3]; Bottom = [int]$Matches[4] }
}

function Find-Label {
    param([xml]$Tree, [string]$Label)
    return $Tree.SelectNodes('//node') | Where-Object {
        $_.GetAttribute('package') -eq $Package -and
        ($_.GetAttribute('text') -eq $Label -or $_.GetAttribute('content-desc') -eq $Label)
    } | Select-Object -First 1
}

function Read-Tree {
    param([string]$Destination)
    $remoteXml = '/sdcard/nina-screen-size-qa.xml'
    [void](Invoke-Adb @('shell', 'uiautomator', 'dump', $remoteXml))
    [void](Invoke-Adb @('pull', $remoteXml, $Destination))
    [xml]$tree = Get-Content -LiteralPath $Destination -Raw -Encoding utf8
    if (-not ($tree.SelectNodes('//node') | Where-Object { $_.GetAttribute('package') -eq $Package })) {
        throw "App UI missing in $Destination"
    }
    return ,$tree
}

function Tap-Label {
    param([xml]$Tree, [string]$Label)
    $node = Find-Label $Tree $Label
    if (-not $node) { throw "Required navigation label missing: $Label" }
    $target = $node.SelectSingleNode('ancestor-or-self::node[@clickable="true"][1]')
    if (-not $target) { throw "Label has no clickable ancestor: $Label" }
    $bounds = Get-Bounds $target
    if (-not $bounds -or $bounds.Right -le $bounds.Left -or $bounds.Bottom -le $bounds.Top) {
        throw "Invalid clickable bounds for $Label"
    }
    $tapX = [int][Math]::Floor(($bounds.Left + $bounds.Right) / 2)
    $tapY = [int][Math]::Floor(($bounds.Top + $bounds.Bottom) / 2)
    [void](Invoke-Adb @('shell', 'input', 'tap', "$tapX", "$tapY"))
    Start-Sleep -Milliseconds $SettleMilliseconds
}

function Read-PngSize {
    param([string]$Path)
    $bytes = [IO.File]::ReadAllBytes($Path)
    if ($bytes.Length -lt 24 -or $bytes[0] -ne 137 -or $bytes[1] -ne 80) { throw "Invalid PNG: $Path" }
    $width = ([int]$bytes[16] -shl 24) -bor ([int]$bytes[17] -shl 16) -bor ([int]$bytes[18] -shl 8) -bor [int]$bytes[19]
    $height = ([int]$bytes[20] -shl 24) -bor ([int]$bytes[21] -shl 16) -bor ([int]$bytes[22] -shl 8) -bor [int]$bytes[23]
    return [pscustomobject]@{ Width = $width; Height = $height }
}

function Capture-Screen {
    param([string]$Stem, [string[]]$RequiredLabels, [int]$ExpectedWidth, [int]$ExpectedHeight)
    $xmlPath = Join-Path $outputPath "$Stem.xml"
    $pngPath = Join-Path $outputPath "$Stem.png"
    $tree = Read-Tree $xmlPath
    [void](Invoke-Adb @('shell', 'screencap', '-p', '/sdcard/nina-screen-size-qa.png'))
    [void](Invoke-Adb @('pull', '/sdcard/nina-screen-size-qa.png', $pngPath))
    $pixels = Read-PngSize $pngPath
    if ($pixels.Width -ne $ExpectedWidth -or $pixels.Height -ne $ExpectedHeight) {
        throw "Display orientation/size mismatch for $Stem`: $($pixels.Width)x$($pixels.Height), expected ${ExpectedWidth}x${ExpectedHeight}"
    }
    $checks = @()
    foreach ($label in $RequiredLabels) {
        $node = Find-Label $tree $label
        if (-not $node) { throw "Required label missing in $Stem`: $label" }
        $bounds = Get-Bounds $node
        if (-not $bounds -or $bounds.Right -le $bounds.Left -or $bounds.Bottom -le $bounds.Top -or
            $bounds.Left -lt 0 -or $bounds.Top -lt 0 -or $bounds.Right -gt $pixels.Width -or $bounds.Bottom -gt $pixels.Height) {
            throw "Required label outside display or without positive bounds in $Stem`: $label"
        }
        $checks += [pscustomobject]@{ Label = $label; Bounds = $node.GetAttribute('bounds'); Passed = $true }
    }
    return [pscustomobject]@{ Tree = $tree; Image = "$Stem.png"; Xml = "$Stem.xml"; PixelWidth = $pixels.Width; PixelHeight = $pixels.Height; Checks = $checks }
}

if ((Invoke-Adb @('get-state')) -ne 'device' -or (Invoke-Adb @('shell', 'getprop', 'ro.kernel.qemu')) -ne '1') {
    throw 'This script is restricted to an online Android emulator; physical devices are never modified'
}
[void](Invoke-Adb @('shell', 'pm', 'path', $Package))
New-Item -ItemType Directory -Force -Path $outputPath | Out-Null
$originalSize = Invoke-Adb @('shell', 'wm', 'size')
$originalDensity = Invoke-Adb @('shell', 'wm', 'density')
$sizeOverride = if ($originalSize -match 'Override size: ([0-9]+x[0-9]+)') { $Matches[1] } else { $null }
$densityOverride = if ($originalDensity -match 'Override density: ([0-9]+)') { $Matches[1] } else { $null }
$originalState = [ordered]@{
    Serial = $Serial; Package = $Package; CapturedAt = [DateTimeOffset]::UtcNow.ToString('o')
    WmSize = $originalSize; WmDensity = $originalDensity; SizeOverride = $sizeOverride; DensityOverride = $densityOverride
    AccelerometerRotation = Read-Setting 'accelerometer_rotation'
    UserRotation = Read-Setting 'user_rotation'; FontScale = Read-Setting 'font_scale'
}
$originalState | ConvertTo-Json | Set-Content -LiteralPath (Join-Path $outputPath 'original-state.json') -Encoding utf8

$matrix = @()
$profiles = @(
    @{ Id = '6in-poke5'; Width = 1072; Height = 1448 },
    @{ Id = '7in-page'; Width = 1264; Height = 1680 },
    @{ Id = '7p8in-nova-air2'; Width = 1404; Height = 1872 }
)
foreach ($profile in $profiles) {
    foreach ($rotation in 0, 1) {
        $orientation = if ($rotation -eq 0) { 'portrait' } else { 'landscape' }
        $matrix += [pscustomobject]@{ Id = "$($profile.Id)-$orientation-dpi300-font1"; Width = $profile.Width; Height = $profile.Height; Rotation = $rotation; Density = 300; FontScale = 1.0 }
    }
}
foreach ($rotation in 0, 1) {
    $orientation = if ($rotation -eq 0) { 'portrait' } else { 'landscape' }
    foreach ($fontScale in 1.5, 2.0) {
        $scaleName = $fontScale.ToString('0.#', [Globalization.CultureInfo]::InvariantCulture)
        $matrix += [pscustomobject]@{ Id = "7in-page-$orientation-dpi300-font$scaleName"; Width = 1264; Height = 1680; Rotation = $rotation; Density = 300; FontScale = $fontScale }
    }
    foreach ($density in 240, 320, 480) {
        $matrix += [pscustomobject]@{ Id = "7in-page-$orientation-dpi$density-font1"; Width = 1264; Height = 1680; Rotation = $rotation; Density = $density; FontScale = 1.0 }
    }
    $matrix += [pscustomobject]@{ Id = "7in-page-$orientation-dpi480-font2"; Width = 1264; Height = 1680; Rotation = $rotation; Density = 480; FontScale = 2.0 }
}
if ($Scenario) {
    $unknown = @($Scenario | Where-Object { $_ -notin $matrix.Id })
    if ($unknown.Count) { throw "Unknown scenarios: $($unknown -join ', ')" }
    $matrix = @($matrix | Where-Object Id -In $Scenario)
}

$results = [Collections.Generic.List[object]]::new()
$failures = [Collections.Generic.List[string]]::new()
$restoreErrors = [Collections.Generic.List[string]]::new()
$startedAt = [DateTimeOffset]::UtcNow.ToString('o')
$apkPath = Join-Path $workspace 'app/build/outputs/apk/debug/app-debug.apk'
$apkHash = if (Test-Path -LiteralPath $apkPath) { (Get-FileHash -LiteralPath $apkPath -Algorithm SHA256).Hash } else { $null }
$apiLevel = Invoke-Adb @('shell', 'getprop', 'ro.build.version.sdk')

try {
    foreach ($case in $matrix) {
        $screens = @()
        try {
            [void](Invoke-Adb @('shell', 'settings', 'put', 'system', 'accelerometer_rotation', '0'))
            [void](Invoke-Adb @('shell', 'settings', 'put', 'system', 'user_rotation', "$($case.Rotation)"))
            [void](Invoke-Adb @('shell', 'wm', 'size', "$($case.Width)x$($case.Height)"))
            [void](Invoke-Adb @('shell', 'wm', 'density', "$($case.Density)"))
            $scale = $case.FontScale.ToString('0.#', [Globalization.CultureInfo]::InvariantCulture)
            [void](Invoke-Adb @('shell', 'settings', 'put', 'system', 'font_scale', $scale))
            [void](Invoke-Adb @('shell', 'am', 'force-stop', $Package))
            [void](Invoke-Adb @('shell', 'am', 'start', '-W', '-n', "$Package/.MainActivity"))
            Start-Sleep -Milliseconds $SettleMilliseconds
            $pixelWidth = if ($case.Rotation -eq 0) { $case.Width } else { $case.Height }
            $pixelHeight = if ($case.Rotation -eq 0) { $case.Height } else { $case.Width }
            $library = Capture-Screen "$($case.Id)-library" @('נינה', 'ספרייה', 'מחברת', 'סטטיסטיקות', 'הגדרות', 'הוספה') $pixelWidth $pixelHeight
            $screens += $library | Select-Object Image, Xml, PixelWidth, PixelHeight, Checks
            Tap-Label $library.Tree 'הגדרות'
            $settings = Capture-Screen "$($case.Id)-settings" @('נינה', 'טיפוגרפיה ועימוד', 'ספרייה', 'מחברת', 'סטטיסטיקות', 'הגדרות') $pixelWidth $pixelHeight
            $screens += $settings | Select-Object Image, Xml, PixelWidth, PixelHeight, Checks
            Tap-Label $settings.Tree 'טיפוגרפיה ועימוד'
            $typography = Capture-Screen "$($case.Id)-typography" @('טיפוגרפיה ועימוד', 'שמירה', 'ביטול') $pixelWidth $pixelHeight
            $screens += $typography | Select-Object Image, Xml, PixelWidth, PixelHeight, Checks
            [void](Invoke-Adb @('shell', 'input', 'keyevent', '4'))
            $results.Add([pscustomobject]@{ Scenario = $case; Passed = $true; Screens = $screens })
            Write-Output "$($case.Id): PASS (library, settings, typography dialog)"
        } catch {
            $reason = $_.Exception.Message
            $failures.Add("$($case.Id): $reason")
            $results.Add([pscustomobject]@{ Scenario = $case; Passed = $false; Error = $reason; Screens = $screens })
            Write-Output "$($case.Id): FAIL $reason"
        }
    }
} finally {
    $restoreActions = @(
        { if ($sizeOverride) { [void](Invoke-Adb @('shell', 'wm', 'size', $sizeOverride)) } else { [void](Invoke-Adb @('shell', 'wm', 'size', 'reset')) } },
        { if ($densityOverride) { [void](Invoke-Adb @('shell', 'wm', 'density', $densityOverride)) } else { [void](Invoke-Adb @('shell', 'wm', 'density', 'reset')) } },
        { Restore-Setting 'font_scale' $originalState.FontScale },
        { Restore-Setting 'user_rotation' $originalState.UserRotation },
        { Restore-Setting 'accelerometer_rotation' $originalState.AccelerometerRotation }
    )
    foreach ($restoreAction in $restoreActions) {
        try { & $restoreAction } catch { $restoreErrors.Add($_.Exception.Message) }
    }
    $restored = $null
    try {
        $restored = [ordered]@{
            WmSize = Invoke-Adb @('shell', 'wm', 'size'); WmDensity = Invoke-Adb @('shell', 'wm', 'density')
            FontScale = Read-Setting 'font_scale'; UserRotation = Read-Setting 'user_rotation'
            AccelerometerRotation = Read-Setting 'accelerometer_rotation'
        }
    } catch {
        $restoreErrors.Add($_.Exception.Message)
    }
    $stateMatches = $restored.WmSize -eq $originalState.WmSize -and $restored.WmDensity -eq $originalState.WmDensity -and
        $restored.FontScale -eq $originalState.FontScale -and $restored.UserRotation -eq $originalState.UserRotation -and
        $restored.AccelerometerRotation -eq $originalState.AccelerometerRotation
    $report = [ordered]@{
        StartedAt = $startedAt; FinishedAt = [DateTimeOffset]::UtcNow.ToString('o'); Serial = $Serial
        ApkSha256 = $apkHash; ApiLevel = $apiLevel
        OriginalState = $originalState; RestoredState = $restored; StateRestoredExactly = $stateMatches
        RestoreErrors = @($restoreErrors); Results = @($results); FailureCount = $failures.Count
        Limitations = 'Emulator pixel/dp/font-scale layout simulation. Physical E Ink, BOOX firmware, actual logical density and refresh behavior are unverified. Bounds checks do not prove glyph wrapping or absence of visual text clipping.'
    }
    $report | ConvertTo-Json -Depth 14 | Set-Content -LiteralPath (Join-Path $outputPath 'results.json') -Encoding utf8
    try { [void](Invoke-Adb @('shell', 'rm', '-f', '/sdcard/nina-screen-size-qa.xml', '/sdcard/nina-screen-size-qa.png')) } catch {
        Write-Warning "Temporary screenshot/XML cleanup skipped: $($_.Exception.Message)"
    }
    Write-Output "Restored original emulator configuration: $stateMatches"
}

if ($restoreErrors.Count -or -not $stateMatches) { throw 'Original emulator configuration could not be restored exactly; inspect results.json and original-state.json' }
if ($failures.Count) { throw "$($failures.Count) scenario(s) failed. See $outputPath\results.json" }
