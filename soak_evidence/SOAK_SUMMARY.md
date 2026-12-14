# IsleCraft 30-Minute Emulator Stability Soak Report

- **Verdict**: **PASS**
- **Device**: `emulator-5554` (PICO Emulator 6.3.0)
- **Package**: `com.bykite.islecraft`
- **APK SHA-256**: `6878EEEEE11C1E6BF9D65D4D6772333BC8ED8B4B208C4E6A56D7B50F08CD6E72`
- **Window**: 2026-12-14 11:30:01+08:00 -> 2026-12-14 12:01:23+08:00
- **Duration**: **1881 s** (target >= 1860 s)
- **Cold-Start -> Exit -> Relaunch Smoke**: PID1=19971 -> stopped='' -> PID2=20271 (clicks: True/True/True)
- **Soak Process Stability**: Initial PID=20271, Final PID=20271, PID restarts=**0**, logcat_exited_early=**False**
- **Target Error Count**: **0** (`E/IsleCraft`, `E/IsleCraft3D`, `E/IsleSoundEngine`, `AndroidRuntime`, `FATAL EXCEPTION`, `ANR`)
- **Action Readback Telemetry**: **343** lines (`I/IsleCraft` + `I/IsleCraft3D`); missing=**0** (time=24, style=22, camera=30, preset=26, grid_tap=6, bridge_delta_2_to_3=6, evolution_toast=7, cutaway=14, timelapse_start=6, timelapse_done=6, mute=13, mesh_sync_e2e=103, cold_restore_azure=1, card_baseline_7_of_8=7, card_unlock_8_of_8=1, undo=13, redo=6, export_json=7, export_obj=6, import_json=7)
- **Emulator E2E Mesh Sync Telemetry (`I/IsleCraft3D`)**:
  - `kotlin_rebuild_ms`: n=103, avg=10.92 ms, p95=25.75 ms, max=50.75 ms
  - `sdk_upload_ms` (7-bucket `replaceWithMeshModel`): n=103, avg=162.08 ms, p95=326.86 ms, max=443.92 ms
  - `e2e_update_ms` (dispatch -> 7-bucket upload): n=103, avg=180.92 ms, p95=351.67 ms, max=644.07 ms
- **Interactions**: Real Spatial UI clicks OK=**170** / 171 (**99.42%**, fail=1), Debug/Grid/Soak-Export ops=**48**
- **Memory (`dumpsys meminfo`)**: Start PSS=251012 KB, End PSS=235612 KB, Max PSS=255412 KB, Delta=-15400 KB
- **Screenshots (>=100 KB)**: 00m=True, 15m=True, 30m=True
- **Evidence Artifacts**:
  - `soak_logcat.txt` (366 lines)
  - `memory_samples.csv` (30 samples)
  - `shot_00m.png`, `shot_15m.png`, `shot_30m.png`

