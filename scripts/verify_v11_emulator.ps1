[CmdletBinding()]
param(
    [string]$Device = 'emulator-5554',
    [switch]$SkipInstall
)

$ErrorActionPreference = 'Stop'
$ProjectRoot = Split-Path -Parent $PSScriptRoot
$Package = 'com.bykite.islecraft'
$ApkPath = Join-Path $ProjectRoot 'app\build\outputs\apk\debug\app-debug.apk'
$AssetsDir = Join-Path $ProjectRoot 'vibelab_assets'
$AuditDir = Join-Path $ProjectRoot 'export_audit'
$PerfLog = Join-Path $AuditDir 'v11_benchmark_logcat.txt'

# Strict shared emulator lock guard BEFORE touching adb
$LockScript = Join-Path (Split-Path -Parent $ProjectRoot) 'emu-lock.ps1'
if (Test-Path $LockScript) {
    $lockStatus = (& powershell -ExecutionPolicy Bypass -File $LockScript status 2>&1 | Out-String).Trim()
    if ($lockStatus -notmatch 'owner=islecraft') {
        throw "Shared emulator lock not owned by 'islecraft' (status: $lockStatus). Acquire lock first via emu-lock.ps1 acquire -Owner islecraft."
    }
}

New-Item -ItemType Directory -Path $AssetsDir -Force | Out-Null
New-Item -ItemType Directory -Path $AuditDir -Force | Out-Null

function Step([string]$Msg) {
    Write-Host "[$(Get-Date -Format 'HH:mm:ss')] $Msg" -ForegroundColor Cyan
}

function Cmd([string]$c, [string]$v = '', [hashtable]$ei = @{}, [hashtable]$es = @{}) {
    $a = @('-s', $Device, 'shell', 'am', 'broadcast', '-a', "$Package.DEBUG_CMD", '-p', $Package, '--es', 'cmd', $c)
    if ($v) { $a += @('--es', 'val', $v) }
    foreach ($k in $ei.Keys) { $a += @('--ei', $k, "$($ei[$k])") }
    foreach ($k in $es.Keys) { $a += @('--es', $k, "$($es[$k])") }
    & adb @a 2>&1 | Out-Null
}

function Shoot2K([string]$FileName) {
    $png = Join-Path $AuditDir ($FileName -replace '\.jpg$', '.png')
    $jpg = Join-Path $AssetsDir $FileName
    & pico-cli camera reset -d $Device 2>&1 | Out-Null
    Start-Sleep -Milliseconds 700
    & pico-cli capture screenshot -d $Device --spatial --size 2560x1440 --replace --out $png 2>&1 | Out-Null
    if (-not (Test-Path $png)) { throw "Screenshot failed: $png" }
    python -c "from PIL import Image; im=Image.open(r'$png').convert('RGB'); im.save(r'$jpg', quality=92, optimize=True)"
    $sz = (Get-Item $jpg).Length
    Step "Shot $FileName -> $sz bytes (2560x1440)"
}

$ApkHash = (Get-FileHash -Path $ApkPath -Algorithm SHA256).Hash
Step "V1.1.0 Debug APK SHA-256: $ApkHash"

if (-not $SkipInstall) {
    Step "Installing V1.1.0 APK..."
    $out = (& adb -s $Device install -r $ApkPath 2>&1 | Out-String)
    if ($out -notmatch 'Success') { throw "Install failed: $out" }
}

# Clean cold launch for Boot Guide screenshot (remove any prior auto-draft so first-boot UI is spotless)
& adb -s $Device logcat -c
& adb -s $Device shell am force-stop $Package
& adb -s $Device shell rm -f "/sdcard/Android/data/$Package/files/exports/draft_autosave.isle.json"
Start-Sleep -Seconds 2
& pico-cli app launch $Package -d $Device | Out-Null
Start-Sleep -Seconds 9

Step "=== 1. Capture 2K V1.1.0 Screenshots ==="
# 00: Cold-start boot guide with golden depth-test-off spire + 江南四笔
Shoot2K 'screenshot_00_boot_guide.jpg'

# Place first bridge (4,1,4) via real stone brush -> bridges 2->3 + live "遇水成桥" seal toast
Cmd 'tap' '' @{ x = 4; y = 1; z = 4 } @{ brush = 'stone' }
Start-Sleep -Milliseconds 1100
Shoot2K 'screenshot_01_jiangnan_day.jpg'

# 02: Jiangnan Night with 2D PBR plaster/tiles + glowing windows + soft halos + Kongming lanterns
Cmd 'time' 'night'
Start-Sleep -Seconds 3
Shoot2K 'screenshot_02_jiangnan_night.jpg'

# 03: Cloud Pavilions Dusk (Mountain Town 5-story pagoda silhouette)
Cmd 'preset' 'cloud_pavilions'
Start-Sleep -Seconds 2
Shoot2K 'screenshot_03_cloud_pavilions_dusk.jpg'

# 05: True Architectural Cross-Section Cutaway on 5-story Cloud Pavilions (L0-L2 exposes floor joists!)
Cmd 'time' 'day'
Cmd 'layer' '' @{ y = 2 }
Cmd 'cutaway' 'on'
Cmd 'camera' 'hero_iso'
Start-Sleep -Seconds 2
Shoot2K 'screenshot_05_cutaway_cloud_pavilions.jpg'
Cmd 'cutaway' 'off'
Start-Sleep -Seconds 1

# 04: Azure Isle Day (Sea Beacon + translucent turquoise canal + whitewash)
Cmd 'preset' 'sea_beacon_isle'
Cmd 'camera' 'hero_iso'
Start-Sleep -Seconds 2
Shoot2K 'screenshot_04_azure_isle_day.jpg'

# 06: Zen Mode Hero Night Showcase (hide side windows -> pure floating diorama for poster!)
Cmd 'preset' 'misty_jiangnan'
Cmd 'tap' '' @{ x = 4; y = 1; z = 4 } @{ brush = 'stone' }
Cmd 'time' 'night'
Cmd 'camera' 'hero_iso'
Cmd 'zen' 'on'
Start-Sleep -Seconds 2
Shoot2K 'screenshot_06_zen_night.jpg'
Cmd 'zen' 'off'
Start-Sleep -Seconds 2

Step "=== 2. A/B Mesh Upload Benchmark (RawMesh + Dirty-Bucket vs Legacy MeshModel) ==="
Cmd 'preset' 'misty_jiangnan'
Cmd 'time' 'day'
Start-Sleep -Seconds 1

# A) RawMesh + Dirty-Bucket (5 bridge toggle edits + 3 preset switches)
Cmd 'raw_mesh' 'on'
Start-Sleep -Milliseconds 900
for ($i = 0; $i -lt 5; $i++) {
    Cmd 'tap' '' @{ x = 4; y = 1; z = 4 } @{ brush = 'stone' }
    Start-Sleep -Milliseconds 500
    Cmd 'undo'
    Start-Sleep -Milliseconds 500
}
Cmd 'preset' 'cloud_pavilions'; Start-Sleep -Milliseconds 700
Cmd 'preset' 'twin_bridge_alley'; Start-Sleep -Milliseconds 700
Cmd 'preset' 'misty_jiangnan'; Start-Sleep -Milliseconds 700

# B) Legacy MeshModel comparison (5 bridge toggle edits + 2 preset switches)
Cmd 'raw_mesh' 'off'
Start-Sleep -Milliseconds 900
for ($i = 0; $i -lt 5; $i++) {
    Cmd 'tap' '' @{ x = 4; y = 1; z = 4 } @{ brush = 'stone' }
    Start-Sleep -Milliseconds 500
    Cmd 'undo'
    Start-Sleep -Milliseconds 500
}
Cmd 'preset' 'cloud_pavilions'; Start-Sleep -Milliseconds 700
Cmd 'preset' 'misty_jiangnan'; Start-Sleep -Milliseconds 700

# Switch back to RawMesh ON
Cmd 'raw_mesh' 'on'
Start-Sleep -Milliseconds 800

Step "=== 3. 3-Scenario Choreographer Frame Interval Benchmark ==="
# Scenario 1: Idle (5s)
Cmd 'frame_reset'
Start-Sleep -Seconds 5
Cmd 'frame_stats' 'idle_5s'
Start-Sleep -Milliseconds 400

# Scenario 2: 360° Auto-Rotate (5s)
Cmd 'autorotate'
Cmd 'frame_reset'
Start-Sleep -Seconds 5
Cmd 'frame_stats' 'rotate_5s'
Cmd 'autorotate'
Start-Sleep -Milliseconds 400

# Scenario 3: Rapid Build (10 edits)
Cmd 'frame_reset'
for ($i = 0; $i -lt 5; $i++) {
    Cmd 'tap' '' @{ x = 4; y = 1; z = 4 } @{ brush = 'stone' }
    Start-Sleep -Milliseconds 300
    Cmd 'undo'
    Start-Sleep -Milliseconds 300
}
Cmd 'frame_stats' 'rapid_build'
Start-Sleep -Milliseconds 500

Step "=== 4. Export All 3 Formats (OBJ+MTL, Binary STL, JSON) & External Python Audit ==="
Cmd 'preset' 'misty_jiangnan'
Cmd 'time' 'night'
Start-Sleep -Seconds 1
Cmd 'export' 'obj' @{} @{ subdir = 'audit' }
Start-Sleep -Seconds 2
Cmd 'export' 'stl' @{} @{ subdir = 'audit' }
Start-Sleep -Seconds 2
Cmd 'export' 'json' @{} @{ subdir = 'audit' }
Start-Sleep -Seconds 2

# Pull exported files from emulator
$RemoteDir = "/sdcard/Android/data/$Package/files/exports/audit"
$PullDir = Join-Path $AuditDir 'pulled'
if (Test-Path $PullDir) { Remove-Item $PullDir -Recurse -Force }
New-Item -ItemType Directory -Path $PullDir -Force | Out-Null
& adb -s $Device pull "$RemoteDir/." $PullDir | Out-Null
Get-ChildItem $PullDir | Format-Table Name, Length

python (Join-Path $ProjectRoot 'scripts\audit_exports.py') --dir $PullDir --out (Join-Path $ProjectRoot 'docs\EXPORT_AUDIT_REPORT.md') --apk-sha256 $ApkHash

Step "=== 5. Dump Benchmark Logcat ==="
(& adb -s $Device logcat -d -v threadtime IsleCraft:I IsleCraft3D:I IsleCraftPerf:I IsleSoundEngine:I AndroidRuntime:E *:S) | Set-Content -Path $PerfLog -Encoding utf8
Step "Saved benchmark logcat -> $PerfLog"
