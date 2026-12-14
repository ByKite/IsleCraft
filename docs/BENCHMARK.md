# IsleCraft 性能基线与验证报告

本文记录 `IsleCraft`（`com.bykite.islecraft`）程序化造景内核 `islecore` 的单测覆盖、纯 JVM 稳态几何重建耗时，以及在 **PICO Emulator 6.3.0** 上实测的端到端网格上传、导出体检与 31 分钟连续运行数据。本地 JVM 计算与模拟器端到端上传分列报告，不包含实体头显帧率声明。

## 1. 测试环境

- **语言与工具链**：Kotlin 2.0.0、Android Gradle Plugin、JDK 21（Microsoft OpenJDK 21.0.8）、`minSdk = 35`、`targetSdk = 35`、`arm64-v8a`
- **空间运行时**：PICO Spatial SDK `6.3.4`（Shared Space 三窗协同：`Form.Volumetric` + 2× `Form.Planar`）
- **模拟器环境**：PICO Emulator `6.3.0`（`emulator-5554`）

## 2. 纯 Kotlin 内核 `islecore` 单测结果

运行命令：

```powershell
.\gradlew.bat testDebugUnitTest --offline --no-daemon --max-workers=2 --console=plain
```

- **结果**：**65 / 65 通过**（0 失败、0 跳过，耗时 `1.231 s`，批次 `2026-12-14T05:08:59Z`）
- **核心覆盖**（`app/src/test/java/com/bykite/islecraft/islecore/IsleCoreTest.kt`）：
  - `10×10×6` 网格边界裁剪、不可变状态、分层裁剪 `upToLayer(maxLayer)` 与重算邻接剖面
  - 12 条东方三维邻接演化规则及 `ruleCounts.filterValues { it > 0 }.keys == activeRules` 精确守恒
  - 实时语法 Diff（`IsleEvolutionDiff`）与 15 秒首桥引导状态机（`FirstBridgeGuideState`）：诗意印章解锁优先级、正增量排序、拆除回退清旧播报、默认 `L1` 跨水格 `(4,1,4)` 焦点引导与成桥后永久撤除
  - 筑境生长回放序列（`IsleTimelapse`）：7 阶段单调累加、稀疏跳过空阶段与末尾等价原网格
  - 纯 Kotlin 五声古韵合成器（`PentatonicSynth`）：10 种音效全部有限无 NaN、峰值控制在 `0.08–0.92` 不削波、起止平滑包络、48 kHz 可重复生成
  - 3 类常驻氛围/定位网格（`IsleAmbientMeshes`）：3D 光框 12 棱边 144 面、两片云带不侵入岛基边界、5 盏孔明灯独立高度层，且全部满足单位法线与零退化三角面
  - 园林细部几何与合法性守恒：悬崖三股抛物线垂瀑、屋脊鸱吻翘尾与瓦楞、水面缺口荷叶与荷苞、月夜灯影、崖边垂藤、八角月洞门与菱形花窗，四座预设全部 7 个材质桶零退化三角面且索引无越界
  - 64 步完整快照撤销/重做栈、跨进程冷启动蓝图恢复、压测子目录隔离、导出体检报告（150 mm 比例包围盒 `X×Z×Y` 与确定性 CRC32 校验码 `ISLE-XXXXXXXX`）

## 3. 纯 JVM 几何重建耗时 vs 模拟器端到端上传耗时

为避免把本地 JVM 算法耗时与设备端实际渲染提交混为一谈，下面分开记录两部分实测数据。

### 3.1 本地 JVM 纯内核稳态重建（40 次采样）

同一单测批次（`2026-12-14T05:08:59Z`）经 15 次 JIT 预热后连续采样 40 次，仅衡量纯 Kotlin 几何生成耗时，不含 SDK 网格上传与头显显示：

| 预设浮岛 | 三角面数 | JVM 均值 | JVM P95 | JVM 最大耗时 | 常驻实体结构 |
| :--- | ---: | ---: | ---: | ---: | :--- |
| 烟雨江南（`misty_jiangnan`） | 13,031 | **0.868 ms** | 1.041 ms | 1.231 ms | 7 材质桶 + 3 辅助实体 |
| 云中悬阁（`cloud_pavilions`） | 12,476 | **0.739 ms** | 0.850 ms | 2.000 ms | 7 材质桶 + 3 辅助实体 |
| 双桥水巷（`twin_bridge_alley`） | 14,557 | **0.881 ms** | 1.130 ms | 2.043 ms | 7 材质桶 + 3 辅助实体 |
| 碧海孤灯（`sea_beacon_isle`） | 11,132 | **0.586 ms** | 0.727 ms | 0.819 ms | 7 材质桶 + 3 辅助实体 |

### 3.2 PICO Emulator 6.3.0 端到端网格上传实测（`I/IsleCraft3D`，`n = 103`）

在 `IsleDioramaStage.syncMeshIfNeeded` 中直接埋点，记录 31 分钟压测期间全部 **103 次**全岛网格更新（涵盖落子增桥、分层剖面切换、5 秒逐层回放、预设切换与撤销重做）在模拟器虚拟化 ARM 环境下的真实耗时：

| 阶段 | 采样数 | 均值 | P95 | 最大耗时 | 说明 |
| :--- | ---: | ---: | ---: | ---: | :--- |
| `kotlin_rebuild_ms` | 103 | **10.92 ms** | 25.75 ms | 50.75 ms | 模拟器虚拟化 ARM 内的 `IsleGrammarEngine.build` 耗时 |
| `sdk_upload_ms` | 103 | **162.08 ms** | 326.86 ms | 443.92 ms | 7 个常驻桶依次调用 `replaceWithMeshModel` 的真实提交耗时 |
| `e2e_update_ms` | 103 | **180.92 ms** | 351.67 ms | 644.07 ms | 从状态派发到 7 桶网格上传完成的总耗时 |

3 套风貌 × 7 材质桶预生成 21 张 `64×4` 全局调色板纹理（约 21 KB）；3 个常驻辅助实体（定位光框、留白云带、月夜孔明灯）只在 `create()` 一次性分配并在 `disposeAll()` 释放，动画帧仅更新 `TransformComponent` 与点光源 `intensity`。

## 4. PICO Emulator 6.3.0 导出体检与 31 分钟长稳压测

### 4.1 设备端导出体检实测

| 产物 | 文件大小 | 顶点 / 三角面 | 150 mm 比例包围盒 | 材质桶 / 校验码 |
| :--- | ---: | ---: | :--- | :--- |
| `twin_bridge_alley.obj` | 3,129,281 B（3.06 MB） | 32,053 / 14,557 | `129.7 × 115.2 × 114.6 mm` | 7/7 桶 · `ISLE-6E45913F` |
| `misty_jiangnan.stl` | 2,477,311 B（2.42 MB） | 28,849 / 13,031 | `123.6 × 127.0 × 112.9 mm` | 7/7 桶 · `ISLE-A725B400` |
| `misty_jiangnan.isle.json` | 5,086 B（5.0 KB） | 28,849 / 13,031 | `123.6 × 127.0 × 112.9 mm` | 稀疏蓝图 · `ISLE-A725B400` |

> 说明：`.STL` 导出直接复用 7 桶渲染网格并按满宽 10 格约 150 mm 比例缩放，用于 3D 预览与切片前处理，未宣称实体打印成品或水密实体。

### 4.2 31 分钟连续稳定性压测（PASS）

压测脚本见 [`scripts/soak_30min.ps1`](../scripts/soak_30min.ps1)，完整摘要、逐分钟内存采样与原始日志归档于 [`soak_evidence/SOAK_SUMMARY.md`](../soak_evidence/SOAK_SUMMARY.md)、[`soak_evidence/memory_samples.csv`](../soak_evidence/memory_samples.csv) 与 [`soak_evidence/soak_logcat.txt`](../soak_evidence/soak_logcat.txt)。

| 指标 | 实测结果（PICO Emulator 6.3.0 / `emulator-5554`） |
| :--- | :--- |
| 结论与时段 | **PASS**（`2026-12-14 11:30:01` → `12:01:23`，连续 **1,881 s** ≥ 1,860 s） |
| APK SHA-256 | `6878EEEEE11C1E6BF9D65D4D6772333BC8ED8B4B208C4E6A56D7B50F08CD6E72` |
| 冷启动 → 强杀 → 重进恢复 | `PID1=19971` → 强杀清空 → `PID2=20271`（3/3 点击通过，重启后从隔离目录无损恢复 `sea_beacon_isle`） |
| 进程与日志连续性 | 同 `PID=20271` 运行全程，**0 次重启**，后台 `logcat` 无提前退出 |
| 目标错误计数 | **0**（`E/IsleCraft`、`E/IsleCraft3D`、`E/IsleSoundEngine`、`AndroidRuntime`、`FATAL EXCEPTION`、`ANR`） |
| 真实空间 UI 点击 | **170 / 171 成功（99.42%）** + 48 次网格/导出/回读交互，覆盖昼夜、风貌、机位、剖面透视、筑境演进、静音切换、规则图鉴与撤销重做 |
| 遥测状态回读 | **343 条**（`I/IsleCraft` + `I/IsleCraft3D`），**20 / 20 类关键事件全命中**（含增桥 `2→3` ×6、演化铭牌 ×7、剖面切换 ×14、筑境回放起止 ×6/6、静音 ×13、端到端网格上传 ×103、印章 `7/8→8/8` 解锁 ×1） |
| 内存曲线（30 次 `dumpsys meminfo`） | 起始 PSS `251,012 KB` · 结束 PSS `235,612 KB` · 峰值 `255,412 KB` · 净变化 **`-15,400 KB`** |
| 首中尾 2K 截图核验 | `shot_00m.png` / `shot_15m.png` / `shot_30m.png`（各约 3.4 MB，均目视确认三窗、孔明灯与云带渲染正常） |
