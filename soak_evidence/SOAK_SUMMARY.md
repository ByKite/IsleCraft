# IsleCraft 30-Minute Emulator Stability Soak Report

- **Verdict**: **PASS**
- **Device**: `emulator-5554` (PICO Emulator 6.3.0)
- **Package**: `com.bykite.islecraft`
- **APK SHA-256**: `22D57295A8AAA5598423527E6AB0748D6AACCFD871F546145B0D65E308FFB9BB`
- **Window**: 2026-12-14 09:33:09+08:00 -> 2026-12-14 10:04:30+08:00
- **Duration**: **1880 s** (target >= 1860 s)
- **Cold-Start -> Exit -> Relaunch Smoke**: PID1=21695 -> stopped='' -> PID2=21963 (clicks: True/True/True)
- **Soak Process Stability**: Initial PID=21963, Final PID=21963, PID restarts=**0**, logcat_exited_early=**False**
- **Target Error Count**: **0** (`E/IsleCraft`, `E/IsleCraft3D`, `AndroidRuntime`, `FATAL EXCEPTION`, `ANR`)
- **Action Readback Telemetry**: **296** lines (`I/IsleCraft`); missing=**0** (time=43, style=40, camera=54, preset=51, grid_tap=12, bridge_delta_2_to_3=12, cold_restore_azure=1, card_baseline_7_of_8=13, card_unlock_8_of_8=1, undo=25, redo=12, export_json=13, export_obj=12, import_json=13)
- **Interactions**: Real Spatial UI clicks OK=**255** / 255 (**100%**, fail=0), Debug/Grid/Soak-Export ops=**97**
- **Memory (`dumpsys meminfo`)**: Start PSS=242017 KB, End PSS=233165 KB, Max PSS=250254 KB, Delta=-8852 KB
- **Screenshots (>=100 KB)**: 00m=True, 15m=True, 30m=True
- **Evidence Artifacts**:
  - `soak_logcat.txt` (299 lines)
  - `memory_samples.csv` (31 samples)
  - `shot_00m.png`, `shot_15m.png`, `shot_30m.png`

