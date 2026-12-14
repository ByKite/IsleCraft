[CmdletBinding()]
param(
    [string]$Device = 'emulator-5554',
    [int]$DurationSeconds = 1860,
    [int]$SampleIntervalSeconds = 60,
    [switch]$SkipInstall,
    [switch]$AllowShort
)

$ErrorActionPreference = 'Continue'
$ProjectRoot = Split-Path -Parent $PSScriptRoot
$Package = 'com.bykite.islecraft'
$ApkPath = Join-Path $ProjectRoot 'app\build\outputs\apk\debug\app-debug.apk'
$OutDir = Join-Path $ProjectRoot 'soak_evidence'

if (-not $AllowShort -and $DurationSeconds -lt 1800) {
    throw "Official soak requires DurationSeconds >= 1800 (got $DurationSeconds). Pass -AllowShort only for quick smoke verification."
}

# Verify shared emulator lock ownership if a workspace emu-lock.ps1 exists in parent directory
$LockScript = Join-Path (Split-Path -Parent $ProjectRoot) 'emu-lock.ps1'
if (Test-Path $LockScript) {
    $lockStatus = (& powershell -ExecutionPolicy Bypass -File $LockScript status 2>&1 | Out-String).Trim()
    if ($lockStatus -notmatch 'owner=islecraft') {
        throw "Shared emulator lock not owned by 'islecraft' (status: $lockStatus). Acquire lock first via emu-lock.ps1 acquire -Owner islecraft."
    }
}

New-Item -ItemType Directory -Path $OutDir -Force | Out-Null

$LogPath = Join-Path $OutDir 'soak_logcat.txt'
$CsvPath = Join-Path $OutDir 'memory_samples.csv'
$SummaryPath = Join-Path $OutDir 'SOAK_SUMMARY.md'

function Write-Step([string]$Msg) {
    $ts = (Get-Date).ToString('HH:mm:ss')
    Write-Host "[$ts] $Msg" -ForegroundColor Cyan
}

function Get-AppPid {
    $raw = (& adb -s $Device shell pidof $Package 2>$null | Out-String).Trim()
    if (-not $raw) { return '' }
    return ($raw -split '\s+')[0]
}

function Get-MemSample {
    $raw = (& adb -s $Device shell dumpsys meminfo $Package 2>$null | Out-String)
    $totalPss = 0
    $javaHeap = 0
    $nativeHeap = 0
    if ($raw -match 'TOTAL PSS:\s+(\d+)') { $totalPss = [int]$Matches[1] }
    if ($raw -match 'Java Heap:\s+(\d+)') { $javaHeap = [int]$Matches[1] }
    if ($raw -match 'Native Heap:\s+(\d+)') { $nativeHeap = [int]$Matches[1] }
    return @{ TotalPssKb = $totalPss; JavaHeapKb = $javaHeap; NativeHeapKb = $nativeHeap }
}

function Invoke-NodeClickExactOrUnique([string]$Needle) {
    $raw = (& pico-cli interact query -d $Device --package $Package --action click --format json 2>$null | Out-String)
    if (-not $raw) { return $false }
    try {
        $json = $raw | ConvertFrom-Json
        $controls = if ($json.data -and $json.data.controls) { $json.data.controls } else { @() }
        $exact = @($controls | Where-Object { "$($_.name)" -eq $Needle -and $_.node })
        $target = if ($exact.Count -ge 1) {
            $exact[0]
        } else {
            $prefix = @($controls | Where-Object { "$($_.name)" -like "$Needle *" -and $_.node })
            if ($prefix.Count -eq 1) {
                $prefix[0]
            } else {
                $matches = @($controls | Where-Object { "$($_.name)" -like "*$Needle*" -and $_.node })
                if ($matches.Count -eq 1) { $matches[0] } else { $null }
            }
        }
        if ($target) {
            $res = (& pico-cli interact perform -d $Device --package $Package --node "$($target.node)" --action-id 16 --format json 2>&1 | Out-String)
            if ($LASTEXITCODE -eq 0 -and $res -notmatch '"tool_status"\s*:\s*"FAILED"' -and $res -notmatch '"errors"\s*:\s*\[\s*\{') { return $true }
        }
    } catch {}
    return $false
}

function Invoke-UiClick([string]$Label) {
    $out = (& pico-cli interact act -d $Device --package $Package --text $Label --action click --format json 2>&1 | Out-String)
    if ($LASTEXITCODE -eq 0 -and $out -notmatch '"tool_status"\s*:\s*"FAILED"' -and $out -notmatch '"errors"\s*:\s*\[\s*\{') {
        return $true
    }
    if ($out -match 'TARGET_AMBIGUOUS|NO_MATCH') {
        return (Invoke-NodeClickExactOrUnique $Label)
    }
    return $false
}

function Invoke-DebugCmd([string]$Cmd, [string]$Val = '', [hashtable]$ExtraInts = @{}, [hashtable]$ExtraStrings = @{}) {
    $a = @('-s', $Device, 'shell', 'am', 'broadcast', '-a', "$Package.DEBUG_CMD", '-p', $Package, '--es', 'cmd', $Cmd)
    if ($Val) { $a += @('--es', 'val', $Val) }
    foreach ($k in $ExtraInts.Keys) {
        $a += @('--ei', $k, "$($ExtraInts[$k])")
    }
    foreach ($k in $ExtraStrings.Keys) {
        $a += @('--es', $k, "$($ExtraStrings[$k])")
    }
    & adb @a 2>&1 | Out-Null
}

function Take-Shot([string]$FileName) {
    $dest = Join-Path $OutDir $FileName
    & pico-cli camera reset -d $Device 2>&1 | Out-Null
    Start-Sleep -Milliseconds 500
    & pico-cli capture screenshot -d $Device --spatial --size 2560x1440 --replace --out $dest 2>&1 | Out-Null
    if (Test-Path $dest) {
        $sz = (Get-Item $dest).Length
        Write-Step "Captured $FileName ($sz bytes)"
        return ($sz -ge 102400)
    }
    Write-Warning "Screenshot capture failed: $FileName"
    return $false
}

function Get-StatsLine([double[]]$Values) {
    if (-not $Values -or $Values.Count -eq 0) { return 'n=0' }
    $sorted = $Values | Sort-Object
    $avg = ($sorted | Measure-Object -Average).Average
    $p95Idx = [Math]::Min($sorted.Count - 1, [int][Math]::Floor(($sorted.Count - 1) * 0.95))
    $p95 = $sorted[$p95Idx]
    $max = $sorted[$sorted.Count - 1]
    return ("n={0}, avg={1:F2} ms, p95={2:F2} ms, max={3:F2} ms" -f $sorted.Count, $avg, $p95, $max)
}

# 1. Pre-check device & APK
Write-Step "Waiting for device $Device..."
& adb -s $Device wait-for-device | Out-Null
Start-Sleep -Seconds 2

if (-not (Test-Path $ApkPath)) {
    throw "Debug APK not found at $ApkPath. Run .\gradlew.bat assembleDebug first."
}
$ApkHash = (Get-FileHash -Path $ApkPath -Algorithm SHA256).Hash
Write-Step "APK SHA256: $ApkHash"

if (-not $SkipInstall) {
    Write-Step "Installing APK on $Device..."
    $installOut = (& adb -s $Device install -r $ApkPath 2>&1 | Out-String)
    if ($LASTEXITCODE -ne 0 -or $installOut -notmatch 'Success') {
        throw "APK install failed: $installOut"
    }
    Write-Step "APK installed cleanly."
}

# 2. Cold-Start -> Interact -> Force-Stop -> Relaunch Smoke Test (strictly self-package only)
Write-Step "=== Phase 1: Cold-start -> Interact -> Exit -> Relaunch Smoke Test ==="
& adb -s $Device logcat -c 2>&1 | Out-Null
& adb -s $Device shell am force-stop $Package 2>&1 | Out-Null
Start-Sleep -Seconds 2
& pico-cli app launch $Package -d $Device 2>&1 | Out-Null
Start-Sleep -Seconds 7

$SmokePid1 = Get-AppPid
if (-not $SmokePid1) { throw "Cold-start failed: no PID for $Package" }
Write-Step "Cold-start PID1 = $SmokePid1"

$SmokeClick1 = Invoke-UiClick '月夜'
Start-Sleep -Seconds 2
$SmokeClick2 = Invoke-UiClick '山城'
Start-Sleep -Seconds 2
$SmokeClick3 = Invoke-UiClick '白昼'
Start-Sleep -Seconds 2

# Cold-restart blueprint persistence smoke: save non-default sea_beacon_isle to isolated soak subdir before force-stop
Invoke-DebugCmd -Cmd 'preset' -Val 'sea_beacon_isle'
Start-Sleep -Seconds 2
Invoke-DebugCmd -Cmd 'export' -Val 'json' -ExtraStrings @{ subdir = 'soak' }
Start-Sleep -Seconds 2
$SmokePassed = ($SmokeClick1 -and $SmokeClick2 -and $SmokeClick3)

& adb -s $Device shell am force-stop $Package 2>&1 | Out-Null
Start-Sleep -Seconds 3
$StoppedPid = Get-AppPid
Write-Step "Post force-stop PID = '$StoppedPid' (expected empty)"

& pico-cli app launch $Package -d $Device 2>&1 | Out-Null
Start-Sleep -Seconds 7
$InitialPid = Get-AppPid
if (-not $InitialPid -or $InitialPid -eq $SmokePid1 -or $StoppedPid -ne '') {
    throw "Relaunch check failed: PID1=$SmokePid1 stopped='$StoppedPid' PID2=$InitialPid"
}
Write-Step "Relaunch PID2 = $InitialPid (fresh clean process). Smoke clicks=$SmokeClick1/$SmokeClick2/$SmokeClick3."

# 3. Start background logcat capture (single :I filter per app tag captures I/W/E/F without overriding)
if (Test-Path $LogPath) { Remove-Item $LogPath -Force }
$LogProc = Start-Process -FilePath 'adb' `
    -ArgumentList @('-s', $Device, 'logcat', '-v', 'threadtime', 'IsleCraft:I', 'IsleCraft3D:I', 'IsleSoundEngine:I', 'AndroidRuntime:E', 'ActivityManager:E', '*:S') `
    -RedirectStandardOutput $LogPath `
    -NoNewWindow -PassThru

Write-Step "Started continuous logcat recorder (PID=$($LogProc.Id)) -> $LogPath"
Start-Sleep -Seconds 1

# Verify cold-restart recovery of sea_beacon_isle from isolated soak subdir (proves persisted .last_blueprint across PIDs)
Invoke-DebugCmd -Cmd 'import_json' -Val '' -ExtraStrings @{ subdir = 'soak' }
Start-Sleep -Seconds 2
# Reset back to Misty Jiangnan + verify live 4th-story Poetic Card unlock (7/8 -> 8/8) + EvolutionToast then undo cleanly
Invoke-DebugCmd -Cmd 'preset' -Val 'misty_jiangnan'
Start-Sleep -Seconds 2
Invoke-DebugCmd -Cmd 'status' -Val ''
Start-Sleep -Milliseconds 800
Invoke-DebugCmd -Cmd 'tap' -Val '' -ExtraInts @{ x = 3; y = 3; z = 3 } -ExtraStrings @{ brush = 'house' }
Start-Sleep -Seconds 1
Invoke-DebugCmd -Cmd 'status' -Val ''
Start-Sleep -Milliseconds 800
Invoke-UiClick '撤销' | Out-Null
Start-Sleep -Seconds 1
"elapsed_sec,timestamp,pid,total_pss_kb,java_heap_kb,native_heap_kb,ui_clicks_ok,ui_clicks_fail,debug_ops" | Out-File -FilePath $CsvPath -Encoding utf8

$StartTime = Get-Date
$UiClicksOk = 0
$UiClicksFail = 0
$DebugOps = 0
$PidRestarts = 0
$LogExitedEarly = $false
$Shot00Ok = $false
$Shot15Ok = $false
$Shot30Ok = $false
$Shot15Taken = $false
$NextSampleAt = 0

$Shot00Ok = Take-Shot 'shot_00m.png'

# Real spatial UI interaction cycle including new cutaway, timelapse, rules encyclopedia, mute & E2E mesh sync
$UiSequence = @(
    @{ Type = 'ui'; Label = '月夜' },
    @{ Type = 'ui'; Label = '平视水巷' },
    @{ Type = 'ui'; Label = '山城' },
    @{ Type = 'ui'; Label = '暮色' },
    @{ Type = 'ui'; Label = '仰观浮岩' },
    @{ Type = 'ui'; Label = '碧海' },
    @{ Type = 'ui'; Label = '白昼' },
    @{ Type = 'ui'; Label = '俯瞰运河' },
    @{ Type = 'ui'; Label = '江南' },
    @{ Type = 'ui'; Label = '全景' },
    @{ Type = 'ui'; Label = '剖面透视' },
    @{ Type = 'ui'; Label = '退出剖面' },
    @{ Type = 'ui'; Label = '360°自转' },
    @{ Type = 'ui'; Label = '暂停自转' },
    @{ Type = 'ui'; Label = '五声' },
    @{ Type = 'ui'; Label = '静音' },
    @{ Type = 'ui'; Label = '规则图鉴' },
    @{ Type = 'ui'; Label = '诗意营造' },
    @{ Type = 'ui'; Label = '导出蓝图' },
    @{ Type = 'ui'; Label = '风物氛围' },
    @{ Type = 'timelapse_cycle' },
    @{ Type = 'node_or_debug'; Needle = '预设_云中悬阁'; Cmd = 'preset'; Val = 'cloud_pavilions' },
    @{ Type = 'node_or_debug'; Needle = '预设_双桥水巷'; Cmd = 'preset'; Val = 'twin_bridge_alley' },
    @{ Type = 'node_or_debug'; Needle = '预设_碧海孤灯'; Cmd = 'preset'; Val = 'sea_beacon_isle' },
    @{ Type = 'node_or_debug'; Needle = '预设_烟雨江南'; Cmd = 'preset'; Val = 'misty_jiangnan' },
    @{ Type = 'tap_grid'; X = 4; Y = 1; Z = 4 },
    @{ Type = 'ui'; Label = '撤销' },
    @{ Type = 'ui'; Label = '重做' },
    @{ Type = 'ui'; Label = '撤销' },
    @{ Type = 'export_cycle' }
)

$StepIdx = 0

try {
    Write-Step "=== Phase 2: Continuous Soak ($DurationSeconds s target) ==="
    while ($true) {
        $elapsed = [int]((Get-Date) - $StartTime).TotalSeconds
        if ($elapsed -ge $DurationSeconds) { break }

        if ($elapsed -ge $NextSampleAt) {
            if ($LogProc.HasExited) {
                $LogExitedEarly = $true
                Write-Warning "Logcat recorder exited unexpectedly at ${elapsed}s!"
            }
            $curPid = Get-AppPid
            if ($curPid -ne $InitialPid) {
                $PidRestarts++
                Write-Warning "PID CHANGED! expected=$InitialPid actual='$curPid' at ${elapsed}s"
            }
            $mem = Get-MemSample
            $iso = (Get-Date).ToString('yyyy-MM-ddTHH:mm:ssK')
            "$elapsed,$iso,$curPid,$($mem.TotalPssKb),$($mem.JavaHeapKb),$($mem.NativeHeapKb),$UiClicksOk,$UiClicksFail,$DebugOps" | Add-Content -Path $CsvPath -Encoding utf8
            Write-Step "Heartbeat ${elapsed}s/${DurationSeconds}s | PID=$curPid | PSS=$($mem.TotalPssKb) KB | Java=$($mem.JavaHeapKb) KB | Native=$($mem.NativeHeapKb) KB | UI_OK=$UiClicksOk UI_FAIL=$UiClicksFail"
            $NextSampleAt = $elapsed + $SampleIntervalSeconds
        }

        if (-not $Shot15Taken -and $elapsed -ge [int]($DurationSeconds / 2)) {
            Invoke-UiClick '全景' | Out-Null
            Invoke-UiClick '月夜' | Out-Null
            Start-Sleep -Seconds 2
            $Shot15Ok = Take-Shot 'shot_15m.png'
            $Shot15Taken = $true
        }

        $action = $UiSequence[$StepIdx % $UiSequence.Count]
        $StepIdx++

        switch ($action.Type) {
            'ui' {
                if (Invoke-UiClick $action.Label) { $UiClicksOk++ } else { $UiClicksFail++ }
                Start-Sleep -Milliseconds 1500
            }
            'timelapse_cycle' {
                if (Invoke-UiClick '筑境演进') {
                    $UiClicksOk++
                    Start-Sleep -Seconds 7
                } else {
                    $UiClicksFail++
                    Invoke-DebugCmd -Cmd 'timelapse' -Val ''
                    $DebugOps++
                    Start-Sleep -Seconds 7
                }
            }
            'node_or_debug' {
                if (Invoke-UiClick $action.Needle) {
                    $UiClicksOk++
                } else {
                    Invoke-DebugCmd -Cmd $action.Cmd -Val $action.Val
                    $DebugOps++
                }
                Start-Sleep -Milliseconds 1700
            }
            'tap_grid' {
                $okLayer = Invoke-NodeClickExactOrUnique "L$($action.Y)"
                Start-Sleep -Milliseconds 600
                $okCell = if ($okLayer) { Invoke-NodeClickExactOrUnique "格网_$($action.X)_$($action.Z)" } else { $false }
                if ($okLayer -and $okCell) {
                    $UiClicksOk += 2
                } else {
                    Invoke-DebugCmd -Cmd 'tap' -Val '' -ExtraInts @{ x = $action.X; y = $action.Y; z = $action.Z }
                    $DebugOps++
                }
                Start-Sleep -Milliseconds 1400
            }
            'export_cycle' {
                Invoke-DebugCmd -Cmd 'export' -Val 'json' -ExtraStrings @{ subdir = 'soak' }
                Start-Sleep -Milliseconds 900
                Invoke-DebugCmd -Cmd 'export' -Val 'obj' -ExtraStrings @{ subdir = 'soak' }
                Start-Sleep -Milliseconds 1200
                Invoke-DebugCmd -Cmd 'import_json' -Val '' -ExtraStrings @{ subdir = 'soak' }
                Start-Sleep -Milliseconds 900
                Invoke-DebugCmd -Cmd 'status' -Val ''
                $DebugOps += 4
            }
        }
    }

    # Final sample & 30m screenshot
    Invoke-UiClick '全景' | Out-Null
    Invoke-UiClick '白昼' | Out-Null
    Start-Sleep -Seconds 2
    $Shot30Ok = Take-Shot 'shot_30m.png'

    $FinalElapsed = [int]((Get-Date) - $StartTime).TotalSeconds
    if ($LogProc.HasExited) {
        $LogExitedEarly = $true
        Write-Warning "Logcat recorder had already exited before soak completion!"
    }
    $FinalPid = Get-AppPid
    if ($FinalPid -ne $InitialPid) { $PidRestarts++ }
    $FinalMem = Get-MemSample
    $isoEnd = (Get-Date).ToString('yyyy-MM-ddTHH:mm:ssK')
    "$FinalElapsed,$isoEnd,$FinalPid,$($FinalMem.TotalPssKb),$($FinalMem.JavaHeapKb),$($FinalMem.NativeHeapKb),$UiClicksOk,$UiClicksFail,$DebugOps" | Add-Content -Path $CsvPath -Encoding utf8
} finally {
    if ($LogProc -and -not $LogProc.HasExited) {
        Stop-Process -Id $LogProc.Id -Force -ErrorAction SilentlyContinue
        Start-Sleep -Milliseconds 500
    }
}

# 4. Strict verification of logcat errors, key telemetry readbacks, E2E mesh sync timings, click rate, and screenshots
$LogLines = if (Test-Path $LogPath) { Get-Content -Path $LogPath } else { @() }
$ErrorLines = @($LogLines | Where-Object {
    $_ -match '\sE\s+(IsleCraft|IsleCraft3D|IsleSoundEngine|AndroidRuntime)\b' -or
    $_ -match 'FATAL EXCEPTION' -or
    $_ -match "ANR in $Package"
})
$TelemetryLines = @($LogLines | Where-Object { $_ -match '\sI\s+(IsleCraft|IsleCraft3D)\b' })

$KotlinMsList = New-Object System.Collections.Generic.List[double]
$SdkUploadMsList = New-Object System.Collections.Generic.List[double]
$E2eMsList = New-Object System.Collections.Generic.List[double]
foreach ($line in $TelemetryLines) {
    if ($line -match 'event=mesh_sync\b.*kotlin_rebuild_ms=([0-9.]+)\s+sdk_upload_ms=([0-9.]+)\s+e2e_update_ms=([0-9.]+)') {
        $KotlinMsList.Add([double]$Matches[1])
        $SdkUploadMsList.Add([double]$Matches[2])
        $E2eMsList.Add([double]$Matches[3])
    }
}

$RequiredEvents = @(
    @{ Name = 'time'; Pattern = 'event=time\b' },
    @{ Name = 'style'; Pattern = 'event=style\b' },
    @{ Name = 'camera'; Pattern = 'event=camera\b' },
    @{ Name = 'preset'; Pattern = 'event=preset:' },
    @{ Name = 'grid_tap'; Pattern = 'event=tap\(' },
    @{ Name = 'bridge_delta_2_to_3'; Pattern = 'event=tap\(4,1,4\)->stone\b.*bridges=3\b' },
    @{ Name = 'evolution_toast'; Pattern = 'event=evolution_toast\b' },
    @{ Name = 'cutaway'; Pattern = 'event=cutaway\b' },
    @{ Name = 'timelapse_start'; Pattern = 'event=timelapse_start\b' },
    @{ Name = 'timelapse_done'; Pattern = 'event=timelapse_done\b' },
    @{ Name = 'mute'; Pattern = 'event=mute\b' },
    @{ Name = 'mesh_sync_e2e'; Pattern = 'event=mesh_sync\b.*sdk_upload_ms=' },
    @{ Name = 'cold_restore_azure'; Pattern = 'event=import_json\s+style=azure_isle\b' },
    @{ Name = 'card_baseline_7_of_8'; Pattern = 'status\b.*cards=7/8' },
    @{ Name = 'card_unlock_8_of_8'; Pattern = 'status\b.*cards=8/8' },
    @{ Name = 'undo'; Pattern = 'event=undo\b' },
    @{ Name = 'redo'; Pattern = 'event=redo\b' },
    @{ Name = 'export_json'; Pattern = 'event=export format=isle\.json subdir=soak' },
    @{ Name = 'export_obj'; Pattern = 'event=export format=obj subdir=soak' },
    @{ Name = 'import_json'; Pattern = 'event=import_json\b' }
)
$MissingEvents = @()
$EventCounts = @()
foreach ($ev in $RequiredEvents) {
    $cnt = @($TelemetryLines | Where-Object { $_ -match $ev.Pattern }).Count
    $EventCounts += "$($ev.Name)=$cnt"
    if ($cnt -lt 1) { $MissingEvents += $ev.Name }
}

$TotalUiClicks = $UiClicksOk + $UiClicksFail
$ClickRate = if ($TotalUiClicks -gt 0) { [math]::Round(($UiClicksOk * 100.0) / $TotalUiClicks, 2) } else { 0.0 }
$MinClicksReq = if ($AllowShort) { 10 } else { 100 }
$ShotsOk = ($Shot00Ok -and $Shot15Ok -and $Shot30Ok)

$Rows = @(Import-Csv -Path $CsvPath)
$FirstPss = if ($Rows.Count -gt 0) { [int]$Rows[0].total_pss_kb } else { 0 }
$LastPss = if ($Rows.Count -gt 0) { [int]$Rows[$Rows.Count - 1].total_pss_kb } else { 0 }
$MaxPss = if ($Rows.Count -gt 0) { ($Rows | Measure-Object -Property total_pss_kb -Maximum).Maximum } else { 0 }
$PssDelta = $LastPss - $FirstPss

$CorePassed = ($FinalElapsed -ge $DurationSeconds) `
    -and $SmokePassed `
    -and (-not $LogExitedEarly) `
    -and ($PidRestarts -eq 0) `
    -and ($ErrorLines.Count -eq 0) `
    -and ($UiClicksOk -ge $MinClicksReq) `
    -and ($ClickRate -ge 95.0) `
    -and ($MissingEvents.Count -eq 0) `
    -and $ShotsOk

$Verdict = if (-not $CorePassed) {
    'FAIL'
} elseif ($FinalElapsed -ge 1800) {
    'PASS'
} else {
    'SHORT_SMOKE_PASS'
}

$Bt = [char]96
$SummaryLines = @(
    "# IsleCraft 30-Minute Emulator Stability Soak Report",
    "",
    "- **Verdict**: **$Verdict**",
    "- **Device**: $Bt$Device$Bt (PICO Emulator 6.3.0)",
    "- **Package**: $Bt$Package$Bt",
    "- **APK SHA-256**: $Bt$ApkHash$Bt",
    "- **Window**: $($StartTime.ToString('yyyy-MM-dd HH:mm:ssK')) -> $((Get-Date).ToString('yyyy-MM-dd HH:mm:ssK'))",
    "- **Duration**: **$FinalElapsed s** (target >= $DurationSeconds s)",
    "- **Cold-Start -> Exit -> Relaunch Smoke**: PID1=$SmokePid1 -> stopped='$StoppedPid' -> PID2=$InitialPid (clicks: $SmokeClick1/$SmokeClick2/$SmokeClick3)",
    "- **Soak Process Stability**: Initial PID=$InitialPid, Final PID=$FinalPid, PID restarts=**$PidRestarts**, logcat_exited_early=**$LogExitedEarly**",
    "- **Target Error Count**: **$($ErrorLines.Count)** (${Bt}E/IsleCraft${Bt}, ${Bt}E/IsleCraft3D${Bt}, ${Bt}E/IsleSoundEngine${Bt}, ${Bt}AndroidRuntime${Bt}, ${Bt}FATAL EXCEPTION${Bt}, ${Bt}ANR${Bt})",
    "- **Action Readback Telemetry**: **$($TelemetryLines.Count)** lines (${Bt}I/IsleCraft${Bt} + ${Bt}I/IsleCraft3D${Bt}); missing=**$($MissingEvents.Count)** ($($EventCounts -join ', '))",
    "- **Emulator E2E Mesh Sync Telemetry (${Bt}I/IsleCraft3D${Bt})**:",
    "  - ${Bt}kotlin_rebuild_ms${Bt}: $(Get-StatsLine $KotlinMsList.ToArray())",
    "  - ${Bt}sdk_upload_ms${Bt} (7-bucket ${Bt}replaceWithMeshModel${Bt}): $(Get-StatsLine $SdkUploadMsList.ToArray())",
    "  - ${Bt}e2e_update_ms${Bt} (dispatch -> 7-bucket upload): $(Get-StatsLine $E2eMsList.ToArray())",
    "- **Interactions**: Real Spatial UI clicks OK=**$UiClicksOk** / $TotalUiClicks (**${ClickRate}%**, fail=$UiClicksFail), Debug/Grid/Soak-Export ops=**$DebugOps**",
    "- **Memory (${Bt}dumpsys meminfo${Bt})**: Start PSS=$FirstPss KB, End PSS=$LastPss KB, Max PSS=$MaxPss KB, Delta=${PssDelta} KB",
    "- **Screenshots (>=100 KB)**: 00m=$Shot00Ok, 15m=$Shot15Ok, 30m=$Shot30Ok",
    "- **Evidence Artifacts**:",
    "  - ${Bt}soak_logcat.txt${Bt} ($($LogLines.Count) lines)",
    "  - ${Bt}memory_samples.csv${Bt} ($($Rows.Count) samples)",
    "  - ${Bt}shot_00m.png${Bt}, ${Bt}shot_15m.png${Bt}, ${Bt}shot_30m.png${Bt}"
)
$Summary = ($SummaryLines -join "`n") + "`n"

Set-Content -Path $SummaryPath -Value $Summary -Encoding utf8
Write-Host ""
Write-Host $Summary -ForegroundColor $(if ($CorePassed) { 'Green' } else { 'Red' })

if (-not $CorePassed) { exit 1 }
exit 0
