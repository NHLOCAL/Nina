#requires -Version 7.0
[CmdletBinding()]
param(
    [ValidatePattern('^emulator-[0-9]+$')][string]$Serial = 'emulator-5556',
    [ValidatePattern('^[A-Za-z0-9_.]+$')][string]$Package = 'org.nina.app',
    [string]$OutputDirectory,
    [string[]]$Scenario,
    [string]$ReaderBookTitle,
    [ValidateSet('.TextReaderActivity', '.reader.EpubReaderActivity', '.reader.PdfReaderActivity')][string]$ReaderActivity,
    [switch]$ReaderOnly,
    [ValidateRange(250, 5000)][int]$SettleMilliseconds = 1000
)

$ErrorActionPreference = 'Stop'
if ([bool]$ReaderBookTitle -ne [bool]$ReaderActivity) {
    throw 'ReaderBookTitle and ReaderActivity must be supplied together for an existing imported book'
}
if ($ReaderOnly -and (-not $ReaderBookTitle -or -not $ReaderActivity)) {
    throw 'ReaderOnly requires ReaderBookTitle and ReaderActivity for an existing imported book'
}
$workspace = Split-Path -Parent $PSScriptRoot
if (-not $OutputDirectory) { $OutputDirectory = Join-Path $workspace 'artifacts/qa/sizes' }
$outputPath = [IO.Path]::GetFullPath($OutputDirectory)
$sdkPath = if ($env:ANDROID_HOME) { $env:ANDROID_HOME } else { Join-Path $env:LOCALAPPDATA 'Android/Sdk' }
$adbPath = Join-Path $sdkPath 'platform-tools/adb.exe'
if (-not (Test-Path -LiteralPath $adbPath)) { $adbPath = (Get-Command adb -ErrorAction Stop).Source }
$uiDumpArguments = @('shell', 'uiautomator', 'dump')
$remoteUiDumpHelper = $null
$uiDumpBackend = 'system uiautomator'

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
    $matches = @($Tree.SelectNodes('//node') | Where-Object {
        $_.GetAttribute('package') -eq $Package -and
        ($_.GetAttribute('text') -eq $Label -or $_.GetAttribute('content-desc') -eq $Label)
    })
    $visible = $matches | Where-Object { $bounds = Get-Bounds $_; $bounds -and $bounds.Right -gt $bounds.Left -and $bounds.Bottom -gt $bounds.Top } | Select-Object -First 1
    if ($visible) { return $visible }
    return $matches | Select-Object -First 1
}

function Read-Tree {
    param([string]$Destination)
    $remoteXml = '/sdcard/nina-screen-size-qa.xml'
    for ($attempt = 1; $attempt -le 3; $attempt++) {
        # A failed dump can exit successfully and leave an old XML behind.
        [void](Invoke-Adb @('shell', 'rm', '-f', $remoteXml))
        if (Test-Path -LiteralPath $Destination) { Remove-Item -LiteralPath $Destination -Force }
        try { $dumpOutput = Invoke-Adb ($uiDumpArguments + @($remoteXml)) }
        catch {
            # API 30 may terminate the helper after it confirms a freshly written dump.
            # Parsing the pulled XML below still verifies completeness; no old file is reused.
            if ($_.Exception.Message -match 'adb exited 137:' -and $_.Exception.Message -match ('dumped to:\s*' + [regex]::Escape($remoteXml))) {
                $dumpOutput = $_.Exception.Message
            } else { throw }
        }
        if ($dumpOutput -match 'null root node returned by UiTestAutomationBridge') {
            if ($attempt -lt 3) { Start-Sleep -Milliseconds 750; continue }
            throw "UI dump failed after 3 attempts for $Destination`: $dumpOutput"
        }
        if ($dumpOutput -match '\bERROR\b' -or
            $dumpOutput -notmatch ('dumped to:\s*' + [regex]::Escape($remoteXml))) {
            throw "UI dump did not confirm success for $Destination`: $dumpOutput"
        }
        [void](Invoke-Adb @('pull', $remoteXml, $Destination))
        if (-not (Test-Path -LiteralPath $Destination -PathType Leaf) -or
            (Get-Item -LiteralPath $Destination).Length -eq 0) {
            throw "Fresh UI dump was not pulled to $Destination"
        }
        [xml]$tree = Get-Content -LiteralPath $Destination -Raw -Encoding utf8
        if (-not ($tree.SelectNodes('//node') | Where-Object { $_.GetAttribute('package') -eq $Package })) {
            throw "App UI missing in $Destination"
        }
        return ,$tree
    }
}

function Initialize-UiDump {
    param([int]$ApiLevel)
    if ($ApiLevel -ne 30) { return }
    # Android 30's stock DumpCommand clips nodes using Display.getSize (app area).
    # Compile a QA-only shell helper retaining the stock dumper and real display bounds.
    $androidJar = Get-ChildItem -LiteralPath (Join-Path $sdkPath 'platforms') -Directory |
        Sort-Object Name -Descending | ForEach-Object { Join-Path $_.FullName 'android.jar' } |
        Where-Object { Test-Path -LiteralPath $_ } | Select-Object -First 1
    $d8Path = Get-ChildItem -LiteralPath (Join-Path $sdkPath 'build-tools') -Directory |
        Sort-Object Name -Descending | ForEach-Object { Join-Path $_.FullName 'd8.bat' } |
        Where-Object { Test-Path -LiteralPath $_ } | Select-Object -First 1
    if (-not $androidJar -or -not $d8Path) { throw 'Android SDK android.jar and d8 are required for accurate API 30 UI dumps' }
    $javacPath = if ($env:JAVA_HOME -and (Test-Path -LiteralPath (Join-Path $env:JAVA_HOME 'bin/javac.exe'))) {
        Join-Path $env:JAVA_HOME 'bin/javac.exe'
    } else { (Get-Command javac -ErrorAction Stop).Source }
    $helperDirectory = Join-Path $outputPath 'ui-dump-helper'
    New-Item -ItemType Directory -Force -Path $helperDirectory | Out-Null
    $sourcePath = Join-Path $PSScriptRoot 'NinaUiDump.java'
    $compileOutput = & $javacPath '-source' '8' '-target' '8' '-encoding' 'UTF-8' '-classpath' $androidJar '-d' $helperDirectory $sourcePath 2>&1
    if ($LASTEXITCODE -ne 0) { throw "UI dump helper compilation failed: $($compileOutput -join ' ')" }
    $dexJar = Join-Path $helperDirectory 'nina-ui-dump.jar'
    if (Test-Path -LiteralPath $dexJar) { Remove-Item -LiteralPath $dexJar -Force }
    $dexOutput = & $d8Path '--lib' $androidJar '--min-api' "$ApiLevel" '--output' $dexJar (Join-Path $helperDirectory 'NinaUiDump.class') 2>&1
    if ($LASTEXITCODE -ne 0 -or -not (Test-Path -LiteralPath $dexJar -PathType Leaf)) {
        throw "UI dump helper dex compilation failed: $($dexOutput -join ' ')"
    }
    $script:remoteUiDumpHelper = "/data/local/tmp/nina-ui-dump-$Serial.jar"
    [void](Invoke-Adb @('push', $dexJar, $remoteUiDumpHelper))
    $script:uiDumpArguments = @('shell', 'env', "CLASSPATH=${remoteUiDumpHelper}:/system/framework/uiautomator.jar", 'app_process', '/system/bin', 'NinaUiDump')
    $script:uiDumpBackend = 'NinaUiDump: stock dumper with Display.getRealSize (API 30)'
}

function Tap-Label {
    param([xml]$Tree, [string]$Label, [System.Xml.XmlElement]$ObservedNode)
    $node = if ($ObservedNode) { $ObservedNode } else { Find-Label $Tree $Label }
    if (-not $node) { throw "Required navigation label missing: $Label" }
    $target = $node.SelectSingleNode('ancestor-or-self::node[@clickable="true"][1]')
    if (-not $target) { throw "Label has no clickable ancestor: $Label" }
    $bounds = Get-Bounds $target
    # Some API 30 floating-window parents expose a zero accessibility rectangle
    # while their visible text child has correct screen bounds. Tap that observed label.
    if (-not $bounds -or $bounds.Right -le $bounds.Left -or $bounds.Bottom -le $bounds.Top) { $bounds = Get-Bounds $node }
    if (-not $bounds -or $bounds.Right -le $bounds.Left -or $bounds.Bottom -le $bounds.Top) {
        throw "Invalid clickable bounds for $Label"
    }
    # Compose may report a clickable Row's full bounds even when a scroll
    # viewport clips its lower half. Use only the observed visible intersection.
    foreach ($viewport in $target.SelectNodes('ancestor::node[@scrollable="true"]')) {
        $viewportBounds = Get-Bounds $viewport
        if (-not $viewportBounds) { throw "Invalid scroll viewport bounds for $Label" }
        $bounds.Left = [Math]::Max($bounds.Left, $viewportBounds.Left)
        $bounds.Top = [Math]::Max($bounds.Top, $viewportBounds.Top)
        $bounds.Right = [Math]::Min($bounds.Right, $viewportBounds.Right)
        $bounds.Bottom = [Math]::Min($bounds.Bottom, $viewportBounds.Bottom)
    }
    if ($bounds.Right -le $bounds.Left -or $bounds.Bottom -le $bounds.Top) {
        throw "Clickable label has no visible intersection with its scroll viewport: $Label"
    }
    $tapX = [int][Math]::Floor(($bounds.Left + $bounds.Right) / 2)
    $tapY = [int][Math]::Floor(($bounds.Top + $bounds.Bottom) / 2)
    [void](Invoke-Adb @('shell', 'input', 'tap', "$tapX", "$tapY"))
    Start-Sleep -Milliseconds $SettleMilliseconds
}

function Get-VisibleBounds {
    param([System.Xml.XmlElement]$Node, [int]$Width, [int]$Height)
    if (-not $Node) { return $null }
    $bounds = Get-Bounds $Node
    if ($bounds -and $bounds.Left -ge 0 -and $bounds.Top -ge 0 -and
        $bounds.Right -le $Width -and $bounds.Bottom -le $Height -and
        $bounds.Right -gt $bounds.Left -and $bounds.Bottom -gt $bounds.Top) { return $bounds }
    return $null
}

function Read-VisibleLabel {
    param([string]$Stem, [string]$Label, [int]$Width, [int]$Height,
        [ValidateSet('Down', 'Up')][string]$Direction = 'Down')
    # Every swipe uses the current app-owned scroll container from a fresh UI dump.
    for ($attempt = 0; $attempt -le 12; $attempt++) {
        $tree = Read-Tree (Join-Path $outputPath "$Stem-navigation-$attempt.xml")
        $node = Find-Label $tree $Label
        if (Get-VisibleBounds $node $Width $Height) { return ,$tree }
        if ($attempt -eq 12) { break }
        $scrollNode = if ($node) { $node.SelectSingleNode('ancestor::node[@scrollable="true"][1]') } else { $null }
        if (-not $scrollNode) {
            $scrollNode = $tree.SelectNodes('//node[@scrollable="true"]') | Where-Object {
                $_.GetAttribute('package') -eq $Package -and (Get-VisibleBounds $_ $Width $Height)
            } | Select-Object -First 1
        }
        $bounds = Get-VisibleBounds $scrollNode $Width $Height
        if (-not $bounds) { throw "No visible app scroll container for required label: $Label" }
        $swipeX = [int](($bounds.Left + $bounds.Right) / 2)
        $swipeStart = [int]($bounds.Top + ($bounds.Bottom - $bounds.Top) * .8)
        $swipeEnd = [int]($bounds.Top + ($bounds.Bottom - $bounds.Top) * .2)
        if ($Direction -eq 'Up') { $swap = $swipeStart; $swipeStart = $swipeEnd; $swipeEnd = $swap }
        [void](Invoke-Adb @('shell', 'input', 'swipe', "$swipeX", "$swipeStart", "$swipeX", "$swipeEnd", '350'))
        Start-Sleep -Milliseconds $SettleMilliseconds
    }
    throw "Required label not visible after bounded scrolling: $Label"
}

function Assert-ReaderActivity {
    $activities = Invoke-Adb @('shell', 'dumpsys', 'activity', 'activities')
    $resumed = @($activities -split "`n" | Where-Object { $_ -match '(mResumedActivity|topResumedActivity):' })
    $shortComponent = [regex]::Escape("$Package/$ReaderActivity")
    $fullComponent = [regex]::Escape("$Package/$Package$ReaderActivity")
    if (-not ($resumed | Where-Object { $_ -match $shortComponent -or $_ -match $fullComponent })) {
        throw "Expected resumed reader activity $Package/$ReaderActivity was not found"
    }
}

function Open-ReaderMenu {
    param([xml]$Tree, [int]$Width, [int]$Height)
    Assert-ReaderActivity
    $surfaces = @($Tree.SelectNodes('//node') | Where-Object {
        $_.GetAttribute('package') -eq $Package -and
        ($_.GetAttribute('class') -match 'WebView$' -or
            $_.GetAttribute('content-desc') -eq 'עמוד PDF; לחיצה ארוכה לבחירת טקסט, שתי אצבעות לזום') -and
        -not $_.SelectSingleNode('ancestor::node[contains(@class,"WebView")]') -and
        (Get-VisibleBounds $_ $Width $Height)
    })
    # Use the native outer WebView: nested accessibility viewports can differ by a
    # pixel after the status strip reserves height. Distinct native surfaces still fail.
    $surfaces = @($surfaces | Group-Object { $_.GetAttribute('bounds') } | ForEach-Object { $_.Group[0] })
    if ($surfaces.Count -ne 1) { throw "Expected one distinct visible reader surface, found $($surfaces.Count)" }
    $bounds = Get-VisibleBounds $surfaces[0] $Width $Height
    # TrackedReaderActivity.tapAt opens the menu in the middle of the reader surface.
    $tapX = [int](($bounds.Left + $bounds.Right) / 2)
    $tapY = [int](($bounds.Top + $bounds.Bottom) / 2)
    [void](Invoke-Adb @('shell', 'input', 'tap', "$tapX", "$tapY"))
    Start-Sleep -Milliseconds $SettleMilliseconds
}

function Get-ExactPositionControl {
    param([xml]$Tree, [int]$Width, [int]$Height)
    $labels = @($Tree.SelectNodes('//node') | Where-Object {
        $_.GetAttribute('package') -eq $Package -and
        $_.GetAttribute('content-desc') -eq 'בחירת מיקום מדויק'
    })
    if ($labels.Count -ne 1) { throw 'Exact position entry must have one accessible label' }
    # Compose exposes the description beside the TextView under a clickable Row.
    $target = $labels[0].SelectSingleNode('ancestor-or-self::node[@clickable="true" and @enabled="true"][1]')
    $bounds = Get-VisibleBounds $target $Width $Height
    if (-not $target -or -not $bounds -or $target.GetAttribute('package') -ne $Package -or
        $target.GetAttribute('scrollable') -eq 'true' -or
        $target.SelectSingleNode('descendant-or-self::node[@content-desc="מיקום בספר" or @class="android.widget.SeekBar" or @content-desc="סגירה וחזרה לקריאה"]')) {
        throw 'Exact position entry must be a visible enabled clickable control separate from the slider and sheet'
    }
    $text = @($target.SelectNodes('descendant-or-self::node') | ForEach-Object {
        $_.GetAttribute('text')
    } | Where-Object { $_ }) -join '|'
    if (-not $text) { throw 'Current position text missing from exact-entry control' }
    return [pscustomobject]@{ Node = $target; Bounds = $bounds; Text = $text }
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
    @{ Id = '7p8in-nova-air2'; Width = 1404; Height = 1872 },
    @{ Id = '10p3in-note'; Width = 1404; Height = 1872; Density = 227 }
)
foreach ($profile in $profiles) {
    foreach ($rotation in 0, 1) {
        $orientation = if ($rotation -eq 0) { 'portrait' } else { 'landscape' }
        $profileDensity = if ($profile.Density) { $profile.Density } else { 300 }
        $matrix += [pscustomobject]@{ Id = "$($profile.Id)-$orientation-dpi$profileDensity-font1"; Width = $profile.Width; Height = $profile.Height; Rotation = $rotation; Density = $profileDensity; FontScale = 1.0 }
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
    Initialize-UiDump ([int]$apiLevel)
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
            [void](Invoke-Adb @('shell', 'am', 'start', '-W', '-f', '0x10008000', '-n', "$Package/.MainActivity"))
            Start-Sleep -Milliseconds $SettleMilliseconds
            $pixelWidth = if ($case.Rotation -eq 0) { $case.Width } else { $case.Height }
            $pixelHeight = if ($case.Rotation -eq 0) { $case.Height } else { $case.Width }
            $library = Capture-Screen "$($case.Id)-library" @('ספרייה', 'מחברת', 'סטטיסטיקות', 'הגדרות', 'הוספה') $pixelWidth $pixelHeight
            $screens += $library | Select-Object Image, Xml, PixelWidth, PixelHeight, Checks
            if (-not $ReaderOnly) {
                Tap-Label $library.Tree 'הגדרות'
                [void](Read-VisibleLabel "$($case.Id)-settings" 'מראה הקריאה' $pixelWidth $pixelHeight)
                $settings = Capture-Screen "$($case.Id)-settings" @('מראה הקריאה', 'ספרייה', 'מחברת', 'סטטיסטיקות', 'הגדרות') $pixelWidth $pixelHeight
                $screens += $settings | Select-Object Image, Xml, PixelWidth, PixelHeight, Checks
                Tap-Label $settings.Tree 'מראה הקריאה'
                $appearance = Capture-Screen "$($case.Id)-appearance" @('מראה הקריאה', 'שמירה', 'ביטול') $pixelWidth $pixelHeight
                $screens += $appearance | Select-Object Image, Xml, PixelWidth, PixelHeight, Checks
                foreach ($control in @(@{ Id = 'preview'; Label = 'תצוגה מקדימה' }, @{ Id = 'font'; Label = 'גופן' })) {
                    [void](Read-VisibleLabel "$($case.Id)-appearance-$($control.Id)" $control.Label $pixelWidth $pixelHeight)
                    $controlScreen = Capture-Screen "$($case.Id)-appearance-$($control.Id)" @('מראה הקריאה', 'שמירה', 'ביטול', $control.Label) $pixelWidth $pixelHeight
                    $screens += $controlScreen | Select-Object Image, Xml, PixelWidth, PixelHeight, Checks
                    if ($control.Id -eq 'font') {
                        Tap-Label $controlScreen.Tree 'גופן'
                        [void](Read-VisibleLabel "$($case.Id)-appearance-font-choices" 'נוטו סריף עברי' $pixelWidth $pixelHeight)
                        $fontChoices = Capture-Screen "$($case.Id)-appearance-font-choices" @('מראה הקריאה', 'שמירה', 'ביטול', 'נוטו סריף עברי') $pixelWidth $pixelHeight
                        $screens += $fontChoices | Select-Object Image, Xml, PixelWidth, PixelHeight, Checks
                        $fontToggle = Read-VisibleLabel "$($case.Id)-appearance-font-collapse" 'גופן' $pixelWidth $pixelHeight 'Up'
                        Tap-Label $fontToggle 'גופן'
                        $controlScreen = Capture-Screen "$($case.Id)-appearance-font-collapsed" @('מראה הקריאה', 'שמירה', 'ביטול', 'גופן') $pixelWidth $pixelHeight
                        $screens += $controlScreen | Select-Object Image, Xml, PixelWidth, PixelHeight, Checks
                    }
                }
                Tap-Label $controlScreen.Tree 'ביטול'
            }
            if ($ReaderBookTitle) {
                if (-not $ReaderOnly) {
                    $settingsAfter = Read-Tree (Join-Path $outputPath "$($case.Id)-settings-after-cancel.xml")
                    Tap-Label $settingsAfter 'ספרייה'
                }
                $bookTree = Read-VisibleLabel "$($case.Id)-reader-book" $ReaderBookTitle $pixelWidth $pixelHeight
                $bookMatches = @($bookTree.SelectNodes('//node') | Where-Object {
                    $_.GetAttribute('package') -eq $Package -and $_.GetAttribute('text') -eq $ReaderBookTitle -and
                    $_.SelectSingleNode('ancestor::node[@clickable="true" and @long-clickable="true"]')
                })
                if ($bookMatches.Count -ne 1) { throw 'ReaderBookTitle must identify exactly one visible library book' }
                Tap-Label $bookTree $ReaderBookTitle $bookMatches[0]
                Assert-ReaderActivity
                $reader = Capture-Screen "$($case.Id)-reader" @() $pixelWidth $pixelHeight
                $readingPosition = $reader.Tree.SelectSingleNode('//node[starts-with(@content-desc,"מיקום הקריאה: ")]')
                $readingContext = $reader.Tree.SelectSingleNode('//node[starts-with(@content-desc,"פרק: ") or starts-with(@content-desc,"הספר: ")]')
                if (-not (Get-VisibleBounds $readingPosition $pixelWidth $pixelHeight) -or
                    -not (Get-VisibleBounds $readingContext $pixelWidth $pixelHeight)) {
                    throw 'Persistent reading status must show position and book/chapter inside the display'
                }
                $screens += $reader | Select-Object Image, Xml, PixelWidth, PixelHeight, Checks
                Open-ReaderMenu $reader.Tree $pixelWidth $pixelHeight
                $menu = Capture-Screen "$($case.Id)-reader-menu" @($ReaderBookTitle, 'סגירה וחזרה לקריאה', 'בחירת מיקום מדויק') $pixelWidth $pixelHeight
                $screens += $menu | Select-Object Image, Xml, PixelWidth, PixelHeight, Checks
                $positionChoice = Get-ExactPositionControl $menu.Tree $pixelWidth $pixelHeight
                $positionText = $positionChoice.Text
                $positionBounds = $positionChoice.Bounds
                $positionX = [int](($positionBounds.Left + $positionBounds.Right) / 2)
                $positionY = [int](($positionBounds.Top + $positionBounds.Bottom) / 2)
                [void](Invoke-Adb @('shell', 'input', 'tap', "$positionX", "$positionY"))
                Start-Sleep -Milliseconds $SettleMilliseconds
                $numberLabel = switch ($ReaderActivity) {
                    '.reader.PdfReaderActivity' { 'מעבר לעמוד' }
                    '.reader.EpubReaderActivity' { 'מעבר למיקום' }
                    '.TextReaderActivity' { 'מעבר לאחוז' }
                }
                $numberEditor = Capture-Screen "$($case.Id)-reader-number-editor" @($ReaderBookTitle, 'סגירה וחזרה לקריאה', $numberLabel, 'מעבר למיקום שנבחר', 'ביטול המעבר') $pixelWidth $pixelHeight
                $numberDescription = Find-Label $numberEditor.Tree $numberLabel
                $numberField = $numberDescription.SelectSingleNode('ancestor-or-self::node[@class="android.widget.EditText"][1]')
                if (-not $numberField -or $numberField.GetAttribute('enabled') -ne 'true' -or
                    $numberField.GetAttribute('focused') -ne 'true' -or
                    -not (Get-VisibleBounds $numberField $pixelWidth $pixelHeight)) {
                    throw 'Exact position input is not exposed as an editable number field'
                }
                $screens += $numberEditor | Select-Object Image, Xml, PixelWidth, PixelHeight, Checks
                Tap-Label $numberEditor.Tree 'ביטול המעבר'
                $numberCancelled = Capture-Screen "$($case.Id)-reader-number-cancelled" @($ReaderBookTitle, 'סגירה וחזרה לקריאה', 'בחירת מיקום מדויק') $pixelWidth $pixelHeight
                $positionAfter = Get-ExactPositionControl $numberCancelled.Tree $pixelWidth $pixelHeight
                if ($positionAfter.Text -ne $positionText -or (Find-Label $numberCancelled.Tree $numberLabel)) {
                    throw 'Cancelling exact position entry did not restore the original position control'
                }
                $screens += $numberCancelled | Select-Object Image, Xml, PixelWidth, PixelHeight, Checks
                $displayLabel = if ($ReaderActivity -eq '.reader.PdfReaderActivity') { 'תצוגת PDF' } else { 'מראה הטקסט' }
                [void](Read-VisibleLabel "$($case.Id)-reader-menu-display" $displayLabel $pixelWidth $pixelHeight)
                $menuDisplay = Capture-Screen "$($case.Id)-reader-menu-display" @($displayLabel, 'סגירה וחזרה לקריאה') $pixelWidth $pixelHeight
                $screens += $menuDisplay | Select-Object Image, Xml, PixelWidth, PixelHeight, Checks
                Tap-Label $menuDisplay.Tree $displayLabel
                $readerAppearance = Capture-Screen "$($case.Id)-reader-appearance" @($displayLabel, 'חזרה בתפריט', 'סגירה וחזרה לקריאה') $pixelWidth $pixelHeight
                $screens += $readerAppearance | Select-Object Image, Xml, PixelWidth, PixelHeight, Checks
                $controls = if ($ReaderActivity -eq '.reader.PdfReaderActivity') {
                    @(@{ Id = 'crop'; Label = 'חיתוך שוליים' }, @{ Id = 'contrast'; Label = 'ניגודיות' })
                } else { @(@{ Id = 'preview'; Label = 'תצוגה מקדימה' }, @{ Id = 'font'; Label = 'גופן' }) }
                foreach ($control in $controls) {
                    [void](Read-VisibleLabel "$($case.Id)-reader-appearance-$($control.Id)" $control.Label $pixelWidth $pixelHeight)
                    $readerControl = Capture-Screen "$($case.Id)-reader-appearance-$($control.Id)" @($displayLabel, 'סגירה וחזרה לקריאה', $control.Label) $pixelWidth $pixelHeight
                    $screens += $readerControl | Select-Object Image, Xml, PixelWidth, PixelHeight, Checks
                    if ($ReaderActivity -eq '.reader.PdfReaderActivity') {
                        Tap-Label $readerControl.Tree $control.Label
                        if ($control.Id -eq 'crop') {
                            $editor = Capture-Screen "$($case.Id)-reader-crop-editor" @('עריכת חיתוך שוליים', 'החלת החיתוך', 'ביטול', 'כלי חיתוך') $pixelWidth $pixelHeight
                            if (Find-Label $editor.Tree 'סגירה וחזרה לקריאה') { throw 'Crop editor must leave the reader sheet and use the native reading surface' }
                            $screens += $editor | Select-Object Image, Xml, PixelWidth, PixelHeight, Checks
                            Tap-Label $editor.Tree 'כלי חיתוך'
                            $cropTools = Capture-Screen "$($case.Id)-reader-crop-tools" @('איפוס', 'חיתוך אוטומטי', 'כוונון מדויק') $pixelWidth $pixelHeight
                            $screens += $cropTools | Select-Object Image, Xml, PixelWidth, PixelHeight, Checks
                            # Back dismisses only the overflow; no reset/auto/apply is invoked.
                            [void](Invoke-Adb @('shell', 'input', 'keyevent', '4'))
                            Start-Sleep -Milliseconds $SettleMilliseconds
                            $editorAfterTools = Capture-Screen "$($case.Id)-reader-crop-tools-dismissed" @('עריכת חיתוך שוליים', 'החלת החיתוך', 'ביטול', 'כלי חיתוך', 'חיתוך שמאל', 'חיתוך ימין') $pixelWidth $pixelHeight
                            $screens += $editorAfterTools | Select-Object Image, Xml, PixelWidth, PixelHeight, Checks
                            $cropSurface = Get-VisibleBounds (Find-Label $editorAfterTools.Tree 'עריכת חיתוך שוליים') $pixelWidth $pixelHeight
                            $leftHandle = Find-Label $editorAfterTools.Tree 'חיתוך שמאל'
                            $rightHandle = Find-Label $editorAfterTools.Tree 'חיתוך ימין'
                            if ($leftHandle.GetAttribute('class') -ne 'android.widget.SeekBar' -or
                                $rightHandle.GetAttribute('class') -ne 'android.widget.SeekBar' -or
                                $leftHandle.GetAttribute('enabled') -ne 'true' -or $rightHandle.GetAttribute('enabled') -ne 'true') {
                                throw 'Native crop edges must expose enabled adjustable handles'
                            }
                            $leftBounds = Get-VisibleBounds $leftHandle $pixelWidth $pixelHeight
                            $rightBounds = Get-VisibleBounds $rightHandle $pixelWidth $pixelHeight
                            $dragStartX = [int](($leftBounds.Left + $leftBounds.Right) / 2)
                            $dragY = [int](($leftBounds.Top + $leftBounds.Bottom) / 2)
                            $rightCenterX = [int](($rightBounds.Left + $rightBounds.Right) / 2)
                            $dragEndX = $dragStartX + [int][Math]::Max(2, [Math]::Round(($rightCenterX - $dragStartX) * .1))
                            if ($rightCenterX -le $dragStartX -or $dragStartX -lt $cropSurface.Left -or
                                $dragEndX -ge $rightCenterX -or $dragEndX -gt $cropSurface.Right -or
                                $dragY -le $cropSurface.Top -or $dragY -ge $cropSurface.Bottom) {
                                throw 'Observed native crop handles do not provide a safe inward edge drag'
                            }
                            [void](Invoke-Adb @('shell', 'input', 'swipe', "$dragStartX", "$dragY", "$dragEndX", "$dragY", '600'))
                            Start-Sleep -Milliseconds $SettleMilliseconds
                            $cropDraft = Capture-Screen "$($case.Id)-reader-crop-drag-draft" @('עריכת חיתוך שוליים', 'החלת החיתוך', 'ביטול', 'כלי חיתוך', 'חיתוך שמאל', 'חיתוך ימין') $pixelWidth $pixelHeight
                            $leftAfter = Get-VisibleBounds (Find-Label $cropDraft.Tree 'חיתוך שמאל') $pixelWidth $pixelHeight
                            $rightAfter = Get-VisibleBounds (Find-Label $cropDraft.Tree 'חיתוך ימין') $pixelWidth $pixelHeight
                            $leftCenterAfter = [int](($leftAfter.Left + $leftAfter.Right) / 2)
                            if ($leftCenterAfter -le $dragStartX + 1 -or
                                $rightAfter.Left -ne $rightBounds.Left -or $rightAfter.Right -ne $rightBounds.Right -or
                                $rightAfter.Top -ne $rightBounds.Top -or $rightAfter.Bottom -ne $rightBounds.Bottom) {
                                throw 'Native crop drag did not move only the left edge inward'
                            }
                            $cropDraft.Checks += [pscustomobject]@{ Label = 'Native left crop edge moved inward'; Bounds = "x:$dragStartX->$leftCenterAfter"; Passed = $true }
                            $screens += $cropDraft | Select-Object Image, Xml, PixelWidth, PixelHeight, Checks
                            Tap-Label $cropDraft.Tree 'ביטול'
                            Assert-ReaderActivity
                            $cropCancelled = Capture-Screen "$($case.Id)-reader-crop-cancelled" @('עמוד PDF; לחיצה ארוכה לבחירת טקסט, שתי אצבעות לזום') $pixelWidth $pixelHeight
                            if (Find-Label $cropCancelled.Tree 'עריכת חיתוך שוליים') { throw 'Crop cancellation did not return to the reading page' }
                            $screens += $cropCancelled | Select-Object Image, Xml, PixelWidth, PixelHeight, Checks
                            Open-ReaderMenu $cropCancelled.Tree $pixelWidth $pixelHeight
                            [void](Read-VisibleLabel "$($case.Id)-reader-menu-after-crop" $displayLabel $pixelWidth $pixelHeight)
                            $menuAfterCrop = Capture-Screen "$($case.Id)-reader-menu-after-crop" @($displayLabel, 'סגירה וחזרה לקריאה') $pixelWidth $pixelHeight
                            $screens += $menuAfterCrop | Select-Object Image, Xml, PixelWidth, PixelHeight, Checks
                            Tap-Label $menuAfterCrop.Tree $displayLabel
                            $readerControl = Capture-Screen "$($case.Id)-reader-appearance-after-crop" @($displayLabel, 'חזרה בתפריט', 'סגירה וחזרה לקריאה') $pixelWidth $pixelHeight
                            $screens += $readerControl | Select-Object Image, Xml, PixelWidth, PixelHeight, Checks
                        } else {
                            [void](Read-VisibleLabel "$($case.Id)-reader-contrast-editor" 'תצוגה מקדימה של ניגודיות העמוד' $pixelWidth $pixelHeight)
                            $editor = Capture-Screen "$($case.Id)-reader-contrast-editor" @('ניגודיות', 'תצוגה מקדימה של ניגודיות העמוד', 'החלה', 'ביטול', 'סגירה וחזרה לקריאה') $pixelWidth $pixelHeight
                            $screens += $editor | Select-Object Image, Xml, PixelWidth, PixelHeight, Checks
                            Tap-Label $editor.Tree 'ביטול'
                            $readerControl = Capture-Screen "$($case.Id)-reader-contrast-cancelled" @($displayLabel, 'חזרה בתפריט', 'סגירה וחזרה לקריאה') $pixelWidth $pixelHeight
                            $screens += $readerControl | Select-Object Image, Xml, PixelWidth, PixelHeight, Checks
                        }
                    } elseif ($control.Id -eq 'font') {
                        Tap-Label $readerControl.Tree 'גופן'
                        [void](Read-VisibleLabel "$($case.Id)-reader-font-choices" 'נוטו סריף עברי' $pixelWidth $pixelHeight)
                        $fontChoices = Capture-Screen "$($case.Id)-reader-font-choices" @($displayLabel, 'חזרה בתפריט', 'סגירה וחזרה לקריאה', 'נוטו סריף עברי') $pixelWidth $pixelHeight
                        $screens += $fontChoices | Select-Object Image, Xml, PixelWidth, PixelHeight, Checks
                        $fontToggle = Read-VisibleLabel "$($case.Id)-reader-font-collapse" 'גופן' $pixelWidth $pixelHeight 'Up'
                        Tap-Label $fontToggle 'גופן'
                        $readerControl = Capture-Screen "$($case.Id)-reader-font-collapsed" @($displayLabel, 'חזרה בתפריט', 'סגירה וחזרה לקריאה', 'גופן') $pixelWidth $pixelHeight
                        $screens += $readerControl | Select-Object Image, Xml, PixelWidth, PixelHeight, Checks
                    }
                }
                Tap-Label $readerControl.Tree 'סגירה וחזרה לקריאה'
                [void](Invoke-Adb @('shell', 'input', 'keyevent', '4'))
            }
            $results.Add([pscustomobject]@{ Scenario = $case; Passed = $true; Screens = $screens })
            Write-Output "$($case.Id): PASS ($($screens.Count) verified screens)"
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
        { Restore-Setting 'accelerometer_rotation' $originalState.AccelerometerRotation },
        { Start-Sleep -Milliseconds 500; Restore-Setting 'user_rotation' $originalState.UserRotation }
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
        ApkSha256 = $apkHash; ApiLevel = $apiLevel; UiDumpBackend = $uiDumpBackend
        ReaderCoverage = if ($ReaderBookTitle) { [ordered]@{ BookTitle = $ReaderBookTitle; Activity = $ReaderActivity; ReaderOnly = [bool]$ReaderOnly } } else { 'Not requested; no book imported or selected by this script' }
        OriginalState = $originalState; RestoredState = $restored; StateRestoredExactly = $stateMatches
        RestoreErrors = @($restoreErrors); Results = @($results); FailureCount = $failures.Count
        Limitations = 'Emulator pixel/dp/font-scale layout simulation. Physical E Ink, BOOX firmware, actual logical density and refresh behavior are unverified. Bounds checks do not prove glyph wrapping or absence of visual text clipping.'
    }
    $report | ConvertTo-Json -Depth 14 | Set-Content -LiteralPath (Join-Path $outputPath 'results.json') -Encoding utf8
    try { [void](Invoke-Adb @('shell', 'rm', '-f', '/sdcard/nina-screen-size-qa.xml', '/sdcard/nina-screen-size-qa.png')) } catch {
        Write-Warning "Temporary screenshot/XML cleanup skipped: $($_.Exception.Message)"
    }
    if ($remoteUiDumpHelper) {
        try { [void](Invoke-Adb @('shell', 'rm', '-f', $remoteUiDumpHelper)) } catch {
            Write-Warning "Temporary UI dump helper cleanup skipped: $($_.Exception.Message)"
        }
    }
    Write-Output "Restored original emulator configuration: $stateMatches"
}

if ($restoreErrors.Count -or -not $stateMatches) { throw 'Original emulator configuration could not be restored exactly; inspect results.json and original-state.json' }
if ($failures.Count) { throw "$($failures.Count) scenario(s) failed. See $outputPath\results.json" }
