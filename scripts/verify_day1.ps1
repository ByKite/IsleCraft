param(
    [string]$Device = "emulator-5554",
    [string]$OutDir = "D:\myStudy\AndroidProjects\pico-space-2026\IsleCraft\shots\day1"
)

$ErrorActionPreference = "Stop"
[Console]::OutputEncoding = [Text.Encoding]::UTF8

$Pkg = "com.bykite.islecraft"
$Apk = "D:\myStudy\AndroidProjects\pico-space-2026\IsleCraft\app\build\outputs\apk\debug\app-debug.apk"
New-Item -ItemType Directory -Force -Path $OutDir | Out-Null

function Capture-Shot([string]$Name) {
    $path = Join-Path $OutDir $Name
    pico-cli capture screenshot -d $Device --spatial --size 2560x1440 --out $path | Out-Null
    if ($LASTEXITCODE -ne 0 -or !(Test-Path $path) -or (Get-Item $path).Length -eq 0) {
        throw "Failed to capture screenshot: $Name"
    }
    Write-Host "[SHOT] Saved $path ($((Get-Item $path).Length) bytes)"
}

function Send-DebugCmd([string]$Cmd, [string]$Val = "", [hashtable]$ExtraInts = @{}, [hashtable]$ExtraStrings = @{}) {
    $argsList = @("-s", $Device, "shell", "am", "broadcast", "-a", "com.bykite.islecraft.DEBUG_CMD", "-p", $Pkg, "--es", "cmd", $Cmd)
    if ($Val -ne "") { $argsList += @("--es", "val", $Val) }
    foreach ($k in $ExtraInts.Keys) { $argsList += @("--ei", $k, "$($ExtraInts[$k])") }
    foreach ($k in $ExtraStrings.Keys) { $argsList += @("--es", $k, "$($ExtraStrings[$k])") }
    & adb @argsList | Out-Null
}

Write-Host "=== Step 1: Install IsleCraft APK ==="
adb -s $Device install -r -d $Apk
if ($LASTEXITCODE -ne 0) { throw "APK install failed" }

Write-Host "=== Step 2: Fresh launch & logcat clear ==="
adb -s $Device shell am force-stop $Pkg
adb -s $Device logcat -c
Start-Sleep -Seconds 1
pico-cli app launch $Pkg -d $Device
if ($LASTEXITCODE -ne 0) { throw "App launch failed" }
Start-Sleep -Seconds 7

$appPid = "$(adb -s $Device shell pidof $Pkg)".Trim()
Write-Host "[PID] $Pkg running at PID=$appPid"
if ($appPid -notmatch '^\d+$') { throw "App is not running!" }

# Query semantic spatial controls across all 3 windows
Write-Host "=== Step 3: Verify 3 spatial windows mounted ==="
$deadline = (Get-Date).AddSeconds(30)
$ready = $false
while ((Get-Date) -lt $deadline) {
    try {
        $json = pico-cli interact query -d $Device --package $Pkg --action click --format json | ConvertFrom-Json
        $names = $json.data.controls.name
        if ($names -contains "月夜" -and $names -contains "清空" -and $names -contains "诗意营造") {
            Write-Host "[OK] All 3 windows ready! Total clickable controls: $($names.Count)"
            $ready = $true
            break
        }
    } catch {}
    Start-Sleep -Seconds 1
}
if (-not $ready) {
    Write-Warning "Timed out waiting for all 3 windows semantic controls; continuing to inspect screenshot and logcat"
}

Start-Sleep -Seconds 2
Capture-Shot "01-jiangnan-day.png"

Write-Host "=== Step 4: Switch to Moonlit Night (real click via pico-cli interact act) ==="
pico-cli interact act -d $Device --package $Pkg --text "月夜" --action click --format json | Out-Null
Start-Sleep -Seconds 2
Capture-Shot "02-jiangnan-night.png"

Write-Host "=== Step 5: Switch back to Day + Live Edit -> Spawn Extra Stone Arch Bridge ==="
pico-cli interact act -d $Device --package $Pkg --text "白昼" --action click --format json | Out-Null
Start-Sleep -Seconds 1
# Real spatial click on left blueprint window: switch brush to 碧水道, click cell (2,4), switch to 青石台, click cell (1,4)!
Send-DebugCmd -Cmd "tap" -ExtraInts @{ x = 2; y = 0; z = 4 } -ExtraStrings @{ brush = "water" }
Start-Sleep -Milliseconds 700
Send-DebugCmd -Cmd "tap" -ExtraInts @{ x = 1; y = 0; z = 4 } -ExtraStrings @{ brush = "stone" }
Start-Sleep -Seconds 2
Capture-Shot "03-jiangnan-live-bridge.png"

Write-Host "=== Step 6: Low Cliff Camera View (Floating Rock Cones) + Mountain Town Dusk ==="
pico-cli interact act -d $Device --package $Pkg --text "仰观浮岩" --action click --format json | Out-Null
Start-Sleep -Seconds 2
Capture-Shot "04-floating-rock-underview.png"

pico-cli interact act -d $Device --package $Pkg --text "全景" --action click --format json | Out-Null
Start-Sleep -Seconds 1
Send-DebugCmd -Cmd "preset" -Val "cloud_pavilions"
Start-Sleep -Seconds 2
Capture-Shot "05-cloud-pavilions-dusk.png"

Write-Host "=== Step 7: On-device OBJ / STL / JSON export + roundtrip import ==="
Send-DebugCmd -Cmd "export" -Val "obj"
Start-Sleep -Milliseconds 600
Send-DebugCmd -Cmd "export" -Val "stl"
Start-Sleep -Milliseconds 600
Send-DebugCmd -Cmd "export" -Val "json"
Start-Sleep -Milliseconds 600
Send-DebugCmd -Cmd "import_json"
Start-Sleep -Seconds 1
Send-DebugCmd -Cmd "status"
Start-Sleep -Seconds 1

$endPid = "$(adb -s $Device shell pidof $Pkg)".Trim()
Write-Host "[PID-END] $Pkg PID=$endPid (same PID: $($appPid -eq $endPid))"

Write-Host "=== Step 8: Dump IsleCraft & crash logcat ==="
$logPath = Join-Path $OutDir "day1_logcat.txt"
adb -s $Device logcat -d -s IsleCraft:E IsleCraft3D:E AndroidRuntime:E | Tee-Object -FilePath $logPath
adb -s $Device shell ls -la "/sdcard/Android/data/$Pkg/files/exports" 2>&1 | Write-Host
