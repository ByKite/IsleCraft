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

# Strict shared emulator lock guard BEFORE touching adb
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
$GfxPath = Join-Path $OutDir 'gfxinfo.txt'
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
    $totalPss = 0; $javaHeap = 0; $nativeHeap = 0
    if ($raw -match 'TOTAL PSS:\s+(\d+)') { $totalPss = [int]$Matches[1] }
    if ($raw -match 'Java Heap:\s+(\d+)') { $javaHeap = [int]$Matches[1] }
    if ($raw -match 'Native Heap:\s+(\d+)') { $nativeHeap = [int]$Matches[1] }
    return @{ TotalPssKb = $totalPss; JavaHeapKb = $javaHeap; NativeHeapKb = $nativeHeap }
}

function Invoke-NodeClickExactOrUnique([string]$Needle) {
    for ($attempt = 0; $attempt -lt 2; $attempt++) {
        $raw = (& pico-cli interact query -d $Device --package $Package --text $Needle --action click --compact --format json 2>$null | Out-String)
        if ($raw) {
            try {
                $json = $raw | ConvertFrom-Json
                $allControls = if ($json.data -and $json.data.controls) { @($json.data.controls) } else { @() }
                # Strictly exclude ScrollView containers that inherit descendant text without publishing click (id=16)
                $controls = @($allControls | Where-Object {
                    $_.node -and $_.role -ne 'ScrollView' -and $_.actions -and (@($_.actions | Where-Object { $_.id -eq 16 -or $_.key -eq 'click' }).Count -gt 0)
                })
                $exact = @($controls | Where-Object { "$($_.name)" -eq $Needle })
                $target = if ($exact.Count -ge 1) {
                    $exact[0]
                } else {
                    $prefix = @($controls | Where-Object { "$($_.name)" -like "$Needle *" })
                    if ($prefix.Count -ge 1) {
                        $prefix[0]
                    } else {
                        $matches = @($controls | Where-Object { "$($_.name)" -like "*$Needle*" })
                        if ($matches.Count -ge 1) { $matches[0] } else { $null }
                    }
                }
                if ($target) {
                    $res = (& pico-cli interact perform -d $Device --package $Package --node "$($target.node)" --action-id 16 --format json 2>&1 | Out-String)
                    if ($LASTEXITCODE -eq 0 -and $res -notmatch '"tool_status"\s*:\s*"FAILED"' -and $res -notmatch '"errors"\s*:\s*\[\s*\{') { return $true }
                }
            } catch {}
        }
        if ($attempt -eq 0) { Start-Sleep -Milliseconds 1200 }
    }
    return $false
}

function Wait-UiReady([string]$ProbeLabel = '格网_4_4', [int]$TimeoutSeconds = 25) {
    $deadline = (Get-Date).AddSeconds($TimeoutSeconds)
    while ((Get-Date) -lt $deadline) {
        $raw = (& pico-cli interact query -d $Device --package $Package --text $ProbeLabel --action click --compact --format json 2>$null | Out-String)
        if ($raw -and $raw -match '"tool_status"\s*:\s*"SUCCESS"' -and $raw -match '"node"\s*:') {
            return $true
        }
        Start-Sleep -Seconds 2
    }
    return $false
}

function Invoke-UiClick([string]$Label) {
    # Always resolve via click-capable controls (action-id=16) so ScrollView / TextView badges never cause false ACTION_NOT_PUBLISHED
    return (Invoke-NodeClickExactOrUnique $Label)
}

function Invoke-DebugCmd([string]$Cmd, [string]$Val = '', [hashtable]$ExtraInts = @{}, [hashtable]$ExtraStrings = @{}) {
    $a = @('-s', $Device, 'shell', 'am', 'broadcast', '-a', "$Package.DEBUG_CMD", '-p', $Package, '--es', 'cmd', $Cmd)
    if ($Val) { $a += @('--es', 'val', $Val) }
    foreach ($k in $ExtraInts.Keys) { $a += @('--ei', $k, "$($ExtraInts[$k])") }
    foreach ($k in $ExtraStrings.Keys) { $a += @('--es', $k, "$($ExtraStrings[$k])") }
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
$GitHead = (& git -C $ProjectRoot rev-parse HEAD 2>$null | Out-String).Trim()
Write-Step "Commit: $GitHead | APK SHA256: $ApkHash"

if (-not $SkipInstall) {
    Write-Step "Installing V1.1 APK on $Device..."
    $installOut = (& adb -s $Device install -r $ApkPath 2>&1 | Out-String)
    if ($LASTEXITCODE -ne 0 -or $installOut -notmatch 'Success') {
        throw "APK install failed: $installOut"
    }
    Write-Step "APK installed cleanly."
}

# 2. Suite A: Zero-Debug Real UI Cold-Start -> First-Bridge Golden Path -> Force-Stop -> Relaunch Smoke
Write-Step "=== Suite A: Zero-Debug Real UI Golden Path + Relaunch Smoke ==="
& adb -s $Device logcat -c 2>&1 | Out-Null
& adb -s $Device shell am force-stop $Package 2>&1 | Out-Null
& adb -s $Device shell rm -f "/sdcard/Android/data/$Package/files/exports/draft_autosave.isle.json" 2>&1 | Out-Null
Start-Sleep -Seconds 2
& pico-cli app launch $Package -d $Device 2>&1 | Out-Null
Start-Sleep -Seconds 8
$Ready1 = Wait-UiReady '格网_4_4' 25
Write-Step "Suite A UI ready=$Ready1"

$SmokePid1 = Get-AppPid
if (-not $SmokePid1) { throw "Cold-start failed: no PID for $Package" }
Write-Step "Cold-start PID1 = $SmokePid1"

# Zero-debug real UI clicks: place first bridge (4,4), switch Dusk/Night, switch style, switch preset via real UI!
$SuiteABridge = Invoke-NodeClickExactOrUnique '格网_4_4'
Start-Sleep -Milliseconds 1600
$SuiteATime1 = Invoke-UiClick '天光·白昼'
Start-Sleep -Milliseconds 1400
$SuiteATime2 = Invoke-UiClick '天光·暮色'
Start-Sleep -Milliseconds 1400
$SuiteAStyle = Invoke-UiClick '暮色山城'
Start-Sleep -Milliseconds 1400
$SuiteAPreset = Invoke-UiClick '碧海孤灯'
Start-Sleep -Milliseconds 1800
$SuiteATabExp = Invoke-UiClick '导出蓝图'
Start-Sleep -Milliseconds 1200
$SuiteASaveJson = Invoke-UiClick '保存 .isle.json 蓝图'
Start-Sleep -Milliseconds 1800
$SuiteAPassed = ($SuiteABridge -and $SuiteATime1 -and $SuiteATime2 -and $SuiteAStyle -and $SuiteAPreset -and $SuiteATabExp -and $SuiteASaveJson)
Write-Step "Suite A (0-Debug Real UI) results: bridge=$SuiteABridge time1=$SuiteATime1 time2=$SuiteATime2 style=$SuiteAStyle preset=$SuiteAPreset tabExp=$SuiteATabExp saveJson=$SuiteASaveJson => $SuiteAPassed"

# Also persist isolated soak blueprint for cross-PID restore check
Invoke-DebugCmd -Cmd 'export' -Val 'json' -ExtraStrings @{ subdir = 'soak' }
Start-Sleep -Seconds 2

& adb -s $Device shell am force-stop $Package 2>&1 | Out-Null
Start-Sleep -Seconds 3
$StoppedPid = Get-AppPid
Write-Step "Post force-stop PID = '$StoppedPid' (expected empty)"

& pico-cli app launch $Package -d $Device 2>&1 | Out-Null
Start-Sleep -Seconds 8
$Ready2 = Wait-UiReady '格网_4_4' 25
$InitialPid = Get-AppPid
if (-not $InitialPid -or $InitialPid -eq $SmokePid1 -or $StoppedPid -ne '') {
    throw "Relaunch check failed: PID1=$SmokePid1 stopped='$StoppedPid' PID2=$InitialPid"
}
Write-Step "Relaunch PID2 = $InitialPid (fresh clean process, ready=$Ready2)."

# Verify real-UI cross-PID auto-draft recovery banner & dismiss it so Tab 1 stays above the fold for Suite B
$AutoDraftRestored = Invoke-UiClick '恢复上次草稿'
Start-Sleep -Milliseconds 1400
Write-Step "Suite B startup auto-draft real UI restore: $AutoDraftRestored"

# 3. Start background logcat capture (includes IsleCraftPerf for real ui_frame_stats!)
if (Test-Path $LogPath) { Remove-Item $LogPath -Force }
$LogProc = Start-Process -FilePath 'adb' `
    -ArgumentList @('-s', $Device, 'logcat', '-v', 'threadtime', 'IsleCraft:I', 'IsleCraft3D:I', 'IsleCraftPerf:I', 'IsleSoundEngine:I', 'AndroidRuntime:E', 'ActivityManager:E', '*:S') `
    -RedirectStandardOutput $LogPath `
    -NoNewWindow -PassThru

Write-Step "Started continuous logcat recorder (PID=$($LogProc.Id)) -> $LogPath"
Start-Sleep -Seconds 1

# Verify cold-restart recovery of azure_isle across PIDs + 4th-story Poetic Card unlock (7/8 -> 8/8) + clean undo
Invoke-DebugCmd -Cmd 'import_json' -Val '' -ExtraStrings @{ subdir = 'soak' }
Start-Sleep -Seconds 2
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
Invoke-DebugCmd -Cmd 'frame_reset' -Val ''
& adb -s $Device shell dumpsys gfxinfo $Package reset 2>&1 | Out-Null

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

# V1.1.0 Real Spatial UI sequence (STRICT: zero silent debug fallback for UI clicks!)
$UiSequence = @(
    @{ Type = 'ui'; Label = '天光·白昼' },
    @{ Type = 'ui'; Label = '视角·全景' },
    @{ Type = 'ui'; Label = '暮色山城' },
    @{ Type = 'ui'; Label = '天光·暮色' },
    @{ Type = 'ui'; Label = '视角·平视水巷' },
    @{ Type = 'ui'; Label = '碧海白岛' },
    @{ Type = 'ui'; Label = '天光·月夜' },
    @{ Type = 'ui'; Label = '视角·俯瞰运河' },
    @{ Type = 'ui'; Label = '白墙黛瓦' },
    @{ Type = 'ui'; Label = '视角·仰观浮岩' },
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
    @{ Type = 'ui'; Label = '云中悬阁' },
    @{ Type = 'ui'; Label = '双桥水巷' },
    @{ Type = 'ui'; Label = '碧海孤灯' },
    @{ Type = 'ui'; Label = '素岩初境' },
    @{ Type = 'ui'; Label = '流水拱桥' },
    @{ Type = 'tap_grid'; X = 4; Y = 1; Z = 4 },
    @{ Type = 'ui'; Label = '撤销' },
    @{ Type = 'ui'; Label = '重做' },
    @{ Type = 'ui'; Label = '撤销' },
    @{ Type = 'ui'; Label = '灵感一笔' },
    @{ Type = 'export_cycle' }
)

$StepIdx = 0

try {
    Write-Step "=== Suite B: Continuous Soak ($DurationSeconds s target) ==="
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
            Invoke-DebugCmd -Cmd 'frame_stats' -Val "soak_${elapsed}s"
            $NextSampleAt = $elapsed + $SampleIntervalSeconds
        }

        if (-not $Shot15Taken -and ($AllowShort -or ($StepIdx % $UiSequence.Count) -eq 0) -and $elapsed -ge [int]($DurationSeconds / 2)) {
            Invoke-DebugCmd -Cmd 'camera' -Val 'hero_iso'
            Invoke-DebugCmd -Cmd 'time' -Val 'night'
            Start-Sleep -Seconds 2
            $Shot15Ok = Take-Shot 'shot_15m.png'
            Invoke-DebugCmd -Cmd 'time' -Val 'day'
            Start-Sleep -Seconds 1
            $Shot15Taken = $true
        }

        $action = $UiSequence[$StepIdx % $UiSequence.Count]
        $StepIdx++

        switch ($action.Type) {
            'ui' {
                if (Invoke-UiClick $action.Label) { $UiClicksOk++ } else {
                    $UiClicksFail++
                    Write-Warning "UI click failed: $($action.Label)"
                }
                Start-Sleep -Milliseconds 1400
            }
            'timelapse_cycle' {
                if (Invoke-UiClick '筑境演进') {
                    $UiClicksOk++
                    Start-Sleep -Seconds 7
                } else {
                    $UiClicksFail++
                    Write-Warning "UI click failed: 筑境演进"
                }
            }
            'tap_grid' {
                $okBrush = Invoke-NodeClickExactOrUnique '青石台'
                Start-Sleep -Milliseconds 400
                $okLayer = if ($okBrush) { Invoke-NodeClickExactOrUnique "L$($action.Y)" } else { $false }
                Start-Sleep -Milliseconds 600
                $okCell = if ($okLayer) { Invoke-NodeClickExactOrUnique "格网_$($action.X)_$($action.Z)" } else { $false }
                if ($okBrush -and $okLayer -and $okCell) {
                    $UiClicksOk += 3
                } else {
                    $UiClicksFail++
                    Write-Warning "Grid tap failed: brush=$okBrush layer=$okLayer cell=$okCell L$($action.Y) ($($action.X),$($action.Z))"
                }
                Start-Sleep -Milliseconds 1400
            }
            'export_cycle' {
                Invoke-DebugCmd -Cmd 'export' -Val 'json' -ExtraStrings @{ subdir = 'soak' }
                Start-Sleep -Milliseconds 900
                Invoke-DebugCmd -Cmd 'export' -Val 'obj' -ExtraStrings @{ subdir = 'soak' }
                Start-Sleep -Milliseconds 1200
                Invoke-DebugCmd -Cmd 'export' -Val 'stl' -ExtraStrings @{ subdir = 'soak' }
                Start-Sleep -Milliseconds 1200
                Invoke-DebugCmd -Cmd 'import_json' -Val '' -ExtraStrings @{ subdir = 'soak' }
                Start-Sleep -Milliseconds 900
                Invoke-DebugCmd -Cmd 'status' -Val ''
                $DebugOps += 5
            }
        }
    }

    # Final frame stats, gfxinfo & 30m screenshot
    Invoke-DebugCmd -Cmd 'frame_stats' -Val 'soak_final'
    Start-Sleep -Milliseconds 600
    (& adb -s $Device shell dumpsys gfxinfo $Package 2>&1 | Out-String) | Set-Content -Path $GfxPath -Encoding utf8

    Invoke-DebugCmd -Cmd 'camera' -Val 'hero_iso'
    Invoke-DebugCmd -Cmd 'time' -Val 'day'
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

# 4. Strict verification
$LogLines = if (Test-Path $LogPath) { Get-Content -Path $LogPath } else { @() }
$ErrorLines = @($LogLines | Where-Object {
    $_ -match '\sE\s+(IsleCraft|IsleCraft3D|IsleSoundEngine|IsleCraftPerf|AndroidRuntime)\b' -or
    $_ -match 'FATAL EXCEPTION' -or
    $_ -match "ANR in $Package"
})
$TelemetryLines = @($LogLines | Where-Object { $_ -match '\sI\s+(IsleCraft|IsleCraft3D|IsleCraftPerf)\b' })

$KotlinMsList = New-Object System.Collections.Generic.List[double]
$SdkUploadMsList = New-Object System.Collections.Generic.List[double]
$E2eMsList = New-Object System.Collections.Generic.List[double]
$DirtyBucketsList = New-Object System.Collections.Generic.List[double]
$RawMeshCount = 0
foreach ($line in $TelemetryLines) {
    if ($line -match 'event=mesh_sync\b.*uploader=(\S+)\s+dirty=(\d+)/7\s+tris=\d+\s+kotlin_rebuild_ms=([0-9.]+)\s+sdk_upload_ms=([0-9.]+)\s+e2e_update_ms=([0-9.]+)') {
        if ($Matches[1] -eq 'raw_mesh') { $RawMeshCount++ }
        $DirtyBucketsList.Add([double]$Matches[2])
        $KotlinMsList.Add([double]$Matches[3])
        $SdkUploadMsList.Add([double]$Matches[4])
        $E2eMsList.Add([double]$Matches[5])
    }
}

$LastFrameStats = ($TelemetryLines | Where-Object { $_ -match 'event=ui_frame_stats\b' } | Select-Object -Last 1)
if (-not $LastFrameStats) { $LastFrameStats = 'none' }

$GfxText = if (Test-Path $GfxPath) { Get-Content -Path $GfxPath -Raw } else { '' }
$GfxJank = if ($GfxText -match 'Janky frames:\s+([^\r\n]+)') { $Matches[1].Trim() } else { 'n/a' }
$GfxP95 = if ($GfxText -match '95th percentile:\s+([^\r\n]+)') { $Matches[1].Trim() } else { 'n/a' }

$RequiredEvents = @(
    @{ Name = 'time'; Pattern = 'event=time\b' },
    @{ Name = 'style'; Pattern = 'event=style\b' },
    @{ Name = 'camera'; Pattern = 'event=camera\b' },
    @{ Name = 'preset_cloud'; Pattern = 'event=preset:cloud_pavilions\b' },
    @{ Name = 'preset_starter'; Pattern = 'event=preset:starter_isle\b' },
    @{ Name = 'grid_tap'; Pattern = 'event=tap\(' },
    @{ Name = 'bridge_delta_2_to_3'; Pattern = 'event=tap\(4,1,4\)->stone\b.*bridges=3\b' },
    @{ Name = 'evolution_toast'; Pattern = 'event=evolution_toast\b' },
    @{ Name = 'cutaway'; Pattern = 'event=cutaway\b' },
    @{ Name = 'timelapse_start'; Pattern = 'event=timelapse_start\b' },
    @{ Name = 'timelapse_done'; Pattern = 'event=timelapse_done\b' },
    @{ Name = 'mute'; Pattern = 'event=mute\b' },
    @{ Name = 'mesh_sync_raw'; Pattern = 'event=mesh_sync\b.*uploader=raw_mesh\b' },
    @{ Name = 'ui_frame_stats'; Pattern = 'event=ui_frame_stats\b' },
    @{ Name = 'cold_restore_azure'; Pattern = 'event=import_json\s+style=azure_isle\b' },
    @{ Name = 'card_baseline_7_of_8'; Pattern = 'status\b.*cards=7/8' },
    @{ Name = 'card_unlock_8_of_8'; Pattern = 'status\b.*cards=8/8' },
    @{ Name = 'undo'; Pattern = 'event=undo\b' },
    @{ Name = 'redo'; Pattern = 'event=redo\b' },
    @{ Name = 'export_json'; Pattern = 'event=export format=isle\.json subdir=soak' },
    @{ Name = 'export_obj'; Pattern = 'event=export format=obj subdir=soak' },
    @{ Name = 'export_stl'; Pattern = 'event=export format=stl subdir=soak' },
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
$AvgDirty = if ($DirtyBucketsList.Count -gt 0) { [math]::Round(($DirtyBucketsList | Measure-Object -Average).Average, 2) } else { 0.0 }

$CorePassed = ($FinalElapsed -ge $DurationSeconds) `
    -and $SuiteAPassed `
    -and (-not $LogExitedEarly) `
    -and ($PidRestarts -eq 0) `
    -and ($ErrorLines.Count -eq 0) `
    -and ($UiClicksOk -ge $MinClicksReq) `
    -and ($ClickRate -ge 95.0) `
    -and ($MissingEvents.Count -eq 0) `
    -and $ShotsOk

$Verdict = if (-not $CorePassed) { 'FAIL' } elseif ($FinalElapsed -ge 1800) { 'PASS' } else { 'SHORT_SMOKE_PASS' }

$Bt = [char]96
$SummaryLines = @(
    "# IsleCraft V1.1.0 30-Minute Emulator Stability Soak Report",
    "",
    "- **Verdict**: **$Verdict**",
    "- **Device**: $Bt$Device$Bt (PICO Emulator 6.3.0)",
    "- **Package**: $Bt$Package$Bt (versionName=1.1.0)",
    "- **Git Commit**: $Bt$GitHead$Bt",
    "- **APK SHA-256**: $Bt$ApkHash$Bt",
    "- **Window**: $($StartTime.ToString('yyyy-MM-dd HH:mm:ssK')) -> $((Get-Date).ToString('yyyy-MM-dd HH:mm:ssK'))",
    "- **Duration**: **$FinalElapsed s** (target >= $DurationSeconds s)",
    "- **Suite A (0-Debug Real UI Golden Path + Relaunch)**: passed=**$SuiteAPassed** (PID1=$SmokePid1 -> stopped='$StoppedPid' -> PID2=$InitialPid)",
    "- **Soak Process Stability**: Initial PID=$InitialPid, Final PID=$FinalPid, PID restarts=**$PidRestarts**, logcat_exited_early=**$LogExitedEarly**",
    "- **Target Error Count**: **$($ErrorLines.Count)** (${Bt}E/IsleCraft${Bt}, ${Bt}E/IsleCraft3D${Bt}, ${Bt}E/IsleSoundEngine${Bt}, ${Bt}E/IsleCraftPerf${Bt}, ${Bt}AndroidRuntime${Bt}, ${Bt}FATAL EXCEPTION${Bt}, ${Bt}ANR${Bt})",
    "- **Action Readback Telemetry**: **$($TelemetryLines.Count)** lines; missing=**$($MissingEvents.Count)** ($($EventCounts -join ', '))",
    "- **Emulator E2E Mesh Sync Telemetry (${Bt}I/IsleCraft3D${Bt})**:",
    "  - Uploader: ${Bt}raw_mesh${Bt} syncs=$RawMeshCount / $($KotlinMsList.Count), avg dirty buckets=**$AvgDirty / 7**",
    "  - ${Bt}kotlin_rebuild_ms${Bt}: $(Get-StatsLine $KotlinMsList.ToArray())",
    "  - ${Bt}sdk_upload_ms${Bt} (Dirty-Bucket ${Bt}RawMesh${Bt}): $(Get-StatsLine $SdkUploadMsList.ToArray())",
    "  - ${Bt}e2e_update_ms${Bt} (dispatch -> upload): $(Get-StatsLine $E2eMsList.ToArray())",
    "- **Android UI Frame Interval (${Bt}Choreographer${Bt} + ${Bt}dumpsys gfxinfo${Bt})**:",
    "  - Latest ${Bt}ui_frame_stats${Bt}: $Bt$LastFrameStats$Bt",
    "  - ${Bt}dumpsys gfxinfo${Bt}: Janky frames = **$GfxJank**, 95th percentile = **$GfxP95**",
    "- **Interactions**: Real Spatial UI clicks OK=**$UiClicksOk** / $TotalUiClicks (**${ClickRate}%**, fail=$UiClicksFail, zero silent debug fallback), Soak Export/Status ops=**$DebugOps**",
    "- **Memory (${Bt}dumpsys meminfo${Bt})**: Start PSS=$FirstPss KB, End PSS=$LastPss KB, Max PSS=$MaxPss KB, Delta=${PssDelta} KB",
    "- **Screenshots (>=100 KB)**: 00m=$Shot00Ok, 15m=$Shot15Ok, 30m=$Shot30Ok",
    "- **Evidence Artifacts**:",
    "  - ${Bt}soak_logcat.txt${Bt} ($($LogLines.Count) lines)",
    "  - ${Bt}memory_samples.csv${Bt} ($($Rows.Count) samples)",
    "  - ${Bt}gfxinfo.txt${Bt}",
    "  - ${Bt}shot_00m.png${Bt}, ${Bt}shot_15m.png${Bt}, ${Bt}shot_30m.png${Bt}"
)
$Summary = ($SummaryLines -join "`n") + "`n"

Set-Content -Path $SummaryPath -Value $Summary -Encoding utf8
Write-Host ""
Write-Host $Summary -ForegroundColor $(if ($CorePassed) { 'Green' } else { 'Red' })

if (-not $CorePassed) { exit 1 }
exit 0
