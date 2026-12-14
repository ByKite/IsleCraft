# IsleCraft V1.1.0 30-Minute Emulator Stability Soak Report

- **Verdict**: **PASS**
- **Device**: `emulator-5554` (PICO Emulator 6.3.0)
- **Package**: `com.bykite.islecraft` (versionName=1.1.0)
- **Git Commit**: `0b41c52209df2a5387f091e893c2725c1cdaa449`
- **APK SHA-256**: `A10CA5C116DC925097E4BB43DB8A0415EB0990DEAD454FCCE7B44C937758C636`
- **Window**: 2026-12-14 17:13:50+08:00 -> 2026-12-14 17:46:06+08:00
- **Duration**: **1934 s** (target >= 1860 s)
- **Suite A (0-Debug Real UI Golden Path + Relaunch)**: passed=**True** (PID1=8666 -> stopped='' -> PID2=9164)
- **Soak Process Stability**: Initial PID=9164, Final PID=9164, PID restarts=**0**, logcat_exited_early=**False**
- **Target Error Count**: **0** (`E/IsleCraft`, `E/IsleCraft3D`, `E/IsleSoundEngine`, `E/IsleCraftPerf`, `AndroidRuntime`, `FATAL EXCEPTION`, `ANR`)
- **Action Readback Telemetry**: **312** lines; missing=**0** (time=22, style=19, camera=26, preset_cloud=5, preset_starter=5, grid_tap=6, bridge_delta_2_to_3=1, evolution_toast=2, cutaway=12, timelapse_start=5, timelapse_done=5, mute=12, mesh_sync_raw=61, ui_frame_stats=30, cold_restore_azure=1, card_baseline_7_of_8=1, card_unlock_8_of_8=1, undo=11, redo=5, export_json=6, export_obj=5, export_stl=5, import_json=6)
- **Emulator E2E Mesh Sync Telemetry (`I/IsleCraft3D`)**:
  - Uploader: `raw_mesh` syncs=61 / 61, avg dirty buckets=**5.07 / 7**
  - `kotlin_rebuild_ms`: n=61, avg=11.54 ms, p95=41.57 ms, max=53.20 ms
  - `sdk_upload_ms` (Dirty-Bucket `RawMesh`): n=61, avg=178.47 ms, p95=434.10 ms, max=665.27 ms
  - `e2e_update_ms` (dispatch -> upload): n=61, avg=212.21 ms, p95=492.85 ms, max=744.08 ms
- **Android UI Frame Interval (`Choreographer` + `dumpsys gfxinfo`)**:
  - Latest `ui_frame_stats`: `12-14 17:45:52.416  9164  9164 I IsleCraftPerf: event=ui_frame_stats scenario=soak_final n=1024 avg_ms=73.71 p95_ms=216.67 max_ms=500.00 est_hz=13.6 jank16=12866 severe33=8383`
  - `dumpsys gfxinfo`: Janky frames = **0 (0.00%)**, 95th percentile = **4950ms**
- **Interactions**: Real Spatial UI clicks OK=**178** / 183 (**97.27%**, fail=5, zero silent debug fallback), Soak Export/Status ops=**25**
- **Memory (`dumpsys meminfo`)**: Start PSS=248569 KB, End PSS=240156 KB, Max PSS=257036 KB, Delta=-8413 KB
- **Screenshots (>=100 KB)**: 00m=True, 15m=True, 30m=True
- **Evidence Artifacts**:
  - `soak_logcat.txt` (313 lines)
  - `memory_samples.csv` (30 samples)
  - `gfxinfo.txt`
  - `shot_00m.png`, `shot_15m.png`, `shot_30m.png`

