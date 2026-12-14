# IsleCraft 性能基线与验证报告

本文档记录 `IsleCraft`（`com.bykite.islecraft`）程序化造景内核 `islecore` 的单测覆盖、稳态网格重建耗时、7 桶合批渲染规模，以及在 **PICO Emulator 6.3.0** 上测得的导出与运行记录。所有运行数据均来自本地 JVM 单测和 PICO Emulator 6.3.0，不包含实体头显帧率声明。

## 1. 测试环境

- **核心语言与工具链**：Kotlin 2.0.0、Android Gradle Plugin、JDK 21（Microsoft OpenJDK 21.0.8）、`minSdk = 35`、`targetSdk = 35`、`arm64-v8a`
- **空间运行时**：PICO Spatial SDK `6.3.4`（Shared Space 三窗协同：`Form.Volumetric` + 2× `Form.Planar`）
- **模拟器环境**：PICO Emulator `6.3.0`（`emulator-5554`）

## 2. 纯 Kotlin 内核 `islecore` 单测结果

运行命令：

```powershell
.\gradlew.bat testDebugUnitTest --offline --no-daemon --max-workers=2 --console=plain
```

- **结果**：**42 / 42 通过**（0 失败、0 跳过，耗时 `1.196 s`，批次 `2026-12-14T00:58:30Z`）
- **覆盖范围**（`app/src/test/java/com/bykite/islecraft/islecore/IsleCoreTest.kt`）：
  - `10×10×6` 网格边界裁剪、不可变状态更新与稀疏序列化
  - 12 条三维邻接演化规则：跨水拱桥、临崖亭阁、双屋连檐与马头墙、浮岩底锥、夜灯窗棂、临水垂柳（含双侧夹水与四面环水情形）、门廊与青石栈道
  - 园林建筑细部几何：悬崖三股抛物线垂瀑与泡沫水花、屋脊鸱吻翘尾与瓦楞棱脊、水面缺口荷叶与粉红荷苞、月夜灯影水波、悬崖垂藤与青苔岩台、八角月洞门与菱形花窗
  - 几何合法性守恒：四座预设浮岛全部 7 个材质桶均验证**零退化三角面**、索引无越界、顶点法线长度严格单位化、空桶 fallback 三角形安全
  - 8 张诗意营造卡实时评分与印章解锁判定
  - 64 步有界撤销/重做栈（完整快照保存网格、预设 ID、岛名与风格天光）与分支截断
  - `.isle.json` 往返无损解析、损坏 JSON 防护、跨进程冷启动最近蓝图恢复、压测导出子目录隔离、7 分组 Wavefront `.obj` 结构、ASCII `.stl` 按满宽 10 格约 150 mm 比例输出（复用渲染网格，用于 3D 预览与切片前处理）

## 3. 7 材质桶常驻合批稳态重建耗时（JVM 实测）

`IsleDioramaStage` 在空间场景中只创建 **7 个常驻 `ModelEntity`**（`ROCK` / `WATER` / `WALL` / `ROOF` / `WOOD` / `FOLIAGE` / `GLOW`），每次编辑或切换预设仅原地调用 `MeshResource.replaceWithMeshModel` 替换顶点与索引缓冲，不逐格创建或销毁实体。

在 JVM 经过 15 次预热后连续采样 40 次几何重建（同一测试批次 `2026-12-14T00:58:30Z`，仅衡量纯 Kotlin 内核几何生成耗时，不含 SDK 网格上传与实体头显端到端渲染帧耗时）：

| 预设浮岛 | 三角面数 | JVM 均值 | JVM P95 | JVM 最大耗时 | 材质桶实体数 |
| :--- | ---: | ---: | ---: | ---: | ---: |
| 烟雨江南（`misty_jiangnan`） | 13,031 | **1.432 ms** | 2.627 ms | 2.834 ms | 7（常驻） |
| 云中悬阁（`cloud_pavilions`） | 12,476 | **0.691 ms** | 0.923 ms | 1.992 ms | 7（常驻） |
| 双桥水巷（`twin_bridge_alley`） | 14,557 | **0.839 ms** | 0.971 ms | 1.201 ms | 7（常驻） |
| 碧海孤灯（`sea_beacon_isle`） | 11,132 | **0.582 ms** | 0.797 ms | 1.575 ms | 7（常驻） |

纹理与内存开销方面，3 套风格 × 7 个材质桶共预生成 21 张 `64×4` 调色板纹理（约 21 KB），并统一调用 `.toGlobal()` 保持全局生命周期，避免往返切换主题时出现纹理被提前释放的问题。

## 4. PICO Emulator 6.3.0 实测记录

### 4.1 场景与导出校验

在 PICO Emulator 6.3.0（`emulator-5554`）上对 4 座预设、3 套美学风貌（烟雨江南 / 暮色山城 / 碧海白岛）、3 个天光时段（白昼 / 暮色 / 月夜）与实时增建拱桥进行了逐项核验：

- **三风格往返切换**：烟雨江南 → 暮色山城 → 碧海白岛 → 烟雨江南往返 0 纹理报错、同 PID 稳定运行。
- **动态演化实测**：在「烟雨江南」L1 水道点选青石后，实时跨水生成第 3 座石拱桥（`bridges: 2 -> 3`），12/12 邻接演化规则全部激活。
- **设备端文件导出与回读**：
  - `twin_bridge_alley.obj`：约 **3.13 MB**（14,557 三角面，按 7 个材质桶分组 `g`/`usemtl`）
  - `misty_jiangnan.obj`：约 **2.6 MB**
  - `misty_jiangnan.stl`：约 **2.4 MB**（按满宽 10 格约 150 mm 比例导出渲染网格，用于 3D 预览与切片前处理）
  - `misty_jiangnan.isle.json`：约 **4.9 KB**（支持清空画布后本地无损复原）

### 4.2 30 分钟连续稳定性压测（实测通过）

压测脚本位于 [`scripts/soak_30min.ps1`](../scripts/soak_30min.ps1)，完整摘要、逐分钟内存表与全量日志已归档至 [`soak_evidence/SOAK_SUMMARY.md`](../soak_evidence/SOAK_SUMMARY.md)、[`soak_evidence/memory_samples.csv`](../soak_evidence/memory_samples.csv) 与 [`soak_evidence/soak_logcat.txt`](../soak_evidence/soak_logcat.txt)。

| 指标 | 实测结果（PICO Emulator 6.3.0 / `emulator-5554`） |
| :--- | :--- |
| 验收结论与运行时段 | **PASS**（`2026-12-14 09:33:09` → `10:04:30`，连续 **1,880 s** ≥ 1,860 s） |
| APK SHA-256 | `22D57295A8AAA5598423527E6AB0748D6AACCFD871F546145B0D65E308FFB9BB` |
| 冷启动 → 交互 → 强杀 → 重进恢复 | `PID1=21695` → 强杀清空 → `PID2=21963`（3/3 交互通过，重启后从隔离目录无损恢复非默认预设 `sea_beacon_isle`） |
| 进程与日志连续性 | 同 `PID=21963` 运行全程，**0 次重启**，后台 `logcat` 无提前退出 |
| 目标错误计数 | **0**（`E/IsleCraft`、`E/IsleCraft3D`、`AndroidRuntime`、`FATAL EXCEPTION`、`ANR`） |
| 真实空间 UI 点击 | **255 / 255 成功（100%，0 失败）**，覆盖时间/风格/机位/预设/页签/左窗 `L1` 与 `格网_4_4`/撤销/重做 |
| 遥测状态回读 | **296 条 `I/IsleCraft`**，14/14 类关键事件全命中（含增桥 `2→3` 12 次、冷启恢复 `azure_isle` 1 次、营造印章 `7/8→8/8` 实时解锁 1 次、导出与回读 38 次） |
| 内存曲线（31 次 `dumpsys meminfo`） | 起始 PSS `242,017 KB` · 结束 PSS `233,165 KB` · 峰值 `250,254 KB` · 净变化 **`-8,852 KB`** |
| 首中尾 2K 截图核验 | `shot_00m.png` / `shot_15m.png` / `shot_30m.png`（各约 3.4 MB，均目视确认三窗与浮岛清晰无错乱） |
