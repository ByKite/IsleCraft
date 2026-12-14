# IsleCraft V1.1.0 性能基线与验证报告

本文记录 `IsleCraft`（`com.bykite.islecraft` · `V1.1.0` · 代码冻结提交 `0b41c52209df2a5387f091e893c2725c1cdaa449`）纯 Kotlin 内核 `islecore` 的单测覆盖、本地 JVM 稳态重建耗时，以及在 **PICO Emulator 6.3.0** 上实测的 52 字节 `RawMesh` vs `MeshModel` A/B 上传对比、外部导出拓扑审计与 31 分钟真 UI 长稳压测结果。本地 JVM 计算、模拟器端到端网格提交与 Android UI 线程采样严格分列报告，不含实体头显帧率声明。

## 1. 测试环境与冻结产物

- **语言与工具链**：Kotlin 2.0.0、Gradle `8.13`、AGP `8.13.2`、JDK 21（Microsoft OpenJDK 21.0.8）、`compileSdk = 35`、`minSdk = 35`、`targetSdk = 35`、`arm64-v8a`
- **空间运行时**：PICO Spatial SDK `6.3.4`（Shared Space 三窗协同：`Form.Volumetric` + 2× `Form.Planar`）
- **模拟器环境**：PICO Emulator `6.3.0`（`emulator-5554`）
- **冻结构建产物**：
  - Debug APK（`31,810,976 B`）：SHA-256 `A10CA5C116DC925097E4BB43DB8A0415EB0990DEAD454FCCE7B44C937758C636`
  - Release Unsigned APK（`25,197,735 B`）：SHA-256 `6B91F2A1CDD5BF0AE8DE38E42E26428F1BA026A514027BC61467B5DA5333FD5B`（`lintVitalRelease` 通过）

## 2. 纯 Kotlin 内核 `islecore` 单测结果

运行命令：

```powershell
.\gradlew.bat testDebugUnitTest --offline --no-daemon --max-workers=2 --console=plain
```

- **结果**：**81 / 81 通过**（0 失败、0 跳过，耗时 `2.696 s`，批次 `2026-12-14T08:54:54.328Z`）
- **核心覆盖**（`app/src/test/java/com/bykite/islecraft/islecore/IsleCoreTest.kt`）：
  - `10×10×6` 网格边界裁剪、不可变状态、真·建筑剖面 `preserveUpperAdjacency`（保留上层邻接、不生成假屋顶、剔除内墙并暴露木梁桁条）
  - 12 条核心东方三维邻接演化规则精确守恒 + 插件化 `IsleRuleRegistry` 与第 13 条参考规则 `CourtyardPaifangRule`（含上层防穿模守卫）
  - 「江南四笔」四步新手引导、「灵感一笔」单步演化推演器、首桥桥下水基守卫、实时语法 Diff 印章解锁保留细部描述
  - 园林细部几何守恒：镂空石栏、拱券楔石、悬崖碎岩、1.22× 垂柳、微型木质乌篷船、三股垂瀑、马头山墙与月夜灯影；全部预设 7 材质桶零退化三角面、单位法线且索引无越界
  - 旋律五声合成器（`PentatonicSynth`）：支持楼层音高与连击升阶加混响，全波形有限无 NaN、防削波包络、48 kHz 可重复生成
  - 9 类常驻氛围/定位/光柱/涟漪网格（`IsleAmbientMeshes`）预算与合法性校验
  - 桶级 `contentHash` 脏桶判定（搭桥落子确保未变 `ROOF` 等桶位级一致跳过上传）
  - 流式 `.OBJ + .MTL`（35 材质 / 28 色带）、紧致 Binary `.STL`（精确 `84 + 50×N` 小端字节序）、原子 `.tmp` 落盘与自动草稿隔离、版本校验与第 5 预设白板 `素岩初境`

## 3. 本地 JVM 重建 vs 模拟器 A/B `RawMesh` 上传对比

### 3.1 本地 JVM 纯内核稳态重建（40 次采样）

同一单测批次（`2026-12-14T08:54:54Z`）经 15 次 JIT 预热后连续采样 40 次，仅衡量纯 Kotlin 几何生成耗时，不含 SDK 上传与头显渲染：

| 预设浮岛 | 三角面数（V1.1.0） | JVM 均值 | JVM P95 | JVM 最大耗时 | 常驻舞台结构 |
| :--- | ---: | ---: | ---: | ---: | :--- |
| 烟雨江南（`misty_jiangnan`） | 13,689 | **1.564 ms** | 2.635 ms | 7.813 ms | 7 材质桶 + 9 氛围 VFX |
| 云中悬阁（`cloud_pavilions`） | 13,386 | **1.430 ms** | 1.823 ms | 2.474 ms | 7 材质桶 + 9 氛围 VFX |
| 双桥水巷（`twin_bridge_alley`） | 15,401 | **2.064 ms** | 3.717 ms | 10.791 ms | 7 材质桶 + 9 氛围 VFX |
| 碧海孤灯（`sea_beacon_isle`） | 12,032 | **1.247 ms** | 1.695 ms | 2.092 ms | 7 材质桶 + 9 氛围 VFX |

> 注：V1.1.0 新增镂空栏杆、桥拱楔石、悬崖碎岩、1.22× 垂柳与微型乌篷船，每座预设平均增加约 650–900 个精致细部三角面，本地 JVM 稳态重建仍保持在 `1.25–2.06 ms`。

### 3.2 PICO Emulator 6.3.0 受控 A/B 网格上传实测（52B `RawMesh` vs `MeshModel`）

为验证 V1.1.0 **52 字节交错 `RawMesh`（`POSITION+NORMAL+正交TANGENT+UV0+白色COLOR`）+ 内容哈希 Dirty-Bucket** 的实际收益，在同一模拟器进程内对同一场景（`misty_jiangnan`，`13,689 ↔ 14,321` 面）反复执行落子搭桥与预设全量切换（原始日志归档于 `export_audit/v11_benchmark_logcat.txt`）：

| 测试组 | 上传路径 | 脏桶数 | 样本数 | `sdk_upload_ms` 均值 | 中位数 | 最小值 | P95 | `e2e_update_ms` 均值 | 提速倍率 |
| :--- | :--- | :---: | ---: | ---: | ---: | ---: | ---: | ---: | :---: |
| 落子搭桥（全部 20 次） | `RawMesh` 52B | `4/7` | 20 | **110.12 ms** | 100.03 ms | 68.36 ms | 195.72 ms | 146.30 ms | **3.23×** |
| 落子搭桥（稳态 10 次） | `RawMesh` 52B | `4/7` | 10 | **91.65 ms** | 88.28 ms | 68.36 ms | 133.71 ms | 116.31 ms | **3.88×** |
| 落子搭桥（基线对比） | `MeshModel` | `4/7` | 10 | 355.42 ms | 311.56 ms | 188.66 ms | 1,073.62 ms | 424.42 ms | 1.00× |
| 落子搭桥（剔除单次 1.07s GC 尖刺） | `MeshModel` | `4/7` | 9 | 275.63 ms | 304.86 ms | 188.66 ms | 342.76 ms | 342.98 ms | — |
| 全量预设切换 | `RawMesh` 52B | `7/7` | 7 | **136.54 ms** | 127.72 ms | 81.24 ms | 207.57 ms | 169.40 ms | **3.45×** |
| 全量预设切换（基线对比） | `MeshModel` | `7/7` | 3 | 470.67 ms | 402.81 ms | 360.08 ms | 649.11 ms | 503.11 ms | 1.00× |

- **关键结论**：52 字节交错 `RawMesh` 配合 Dirty-Bucket 在模拟环境下实现 **3.1×–3.9×** 的 GPU 网格上传加速（稳态搭桥低至 `68.36 ms`），且经 2K 实拍对比与 `MeshModel` PBR 色彩 100% 一致、无任何法线色偏。

## 4. 外部独立导出拓扑审计（PASS）

使用零 Kotlin 依赖的独立 Python 解析脚本 [`scripts/audit_exports.py`](../scripts/audit_exports.py) 校验冻结 APK（SHA-256 `A10CA5C1...`）在模拟器上导出的 `misty_jiangnan`（月夜）全部产物，完整报告见 [`docs/EXPORT_AUDIT_REPORT.md`](EXPORT_AUDIT_REPORT.md)：

| 产物 | 文件大小 | 核心结构与合法性 | 比例包围盒 / 校验码 |
| :--- | ---: | :--- | :--- |
| `misty_jiangnan.obj` | 2,949,072 B（2.81 MiB） | `30,251` 顶点 / `13,689` 面 / 7 分组 / 24 子带 `usemtl`；缺失、越界、非有限、退化面均为 **0** | `56.19 × 55.60 × 57.67 cm`（100× OBJ 比例） |
| `misty_jiangnan.mtl` | 3,977 B | **35 条材质**（7 基础 + 28 色调子带，含 31 自发光带），与 OBJ 引用 100% 对齐 | — |
| `misty_jiangnan.stl`（Binary） | **684,534 B**（668.5 KiB） | 精确等于 `84 + 50 × 13,689`，较 V1.0 ASCII（2.42 MB）缩小 **72%**；0 非法线、0 零面积面 | `123.62 × 122.33 × 126.88 mm`（150 mm 展示比例渲染网格） |
| `misty_jiangnan.isle.json` | 5,088 B（5.0 KB） | `schemaVersion = v1`，64 格有效体素（0 越界、0 重复坐标） | `ISLE-DA637BEE` |

> 说明：Binary `.STL` 直接复用 7 桶渲染网格并按 150 mm 展示比例缩放，用于 3D 预览与切片前检视，不宣称水密直打成品。

## 5. 31 分钟真 UI 连续稳定性压测（PASS）

压测脚本见 [`scripts/soak_30min.ps1`](../scripts/soak_30min.ps1)，完整报告、30 次内存采样与原始日志归档于 [`soak_evidence/SOAK_SUMMARY.md`](../soak_evidence/SOAK_SUMMARY.md)、[`soak_evidence/memory_samples.csv`](../soak_evidence/memory_samples.csv)、[`soak_evidence/soak_logcat.txt`](../soak_evidence/soak_logcat.txt) 与 [`soak_evidence/gfxinfo.txt`](../soak_evidence/gfxinfo.txt)：

| 指标 | 实测结果（PICO Emulator 6.3.0 / `emulator-5554`） |
| :--- | :--- |
| 结论与时段 | **PASS**（`2026-12-14 17:13:50+08:00` → `17:46:06+08:00`，连续 **1,934 s** ≥ 1,860 s） |
| 冻结提交与 APK SHA-256 | `0b41c52209df2a5387f091e893c2725c1cdaa449` · `A10CA5C116DC925097E4BB43DB8A0415EB0990DEAD454FCCE7B44C937758C636` |
| Suite A 零调试真 UI + 重启恢复 | **True**（冷启 `PID1=8666` 真 UI 完成搭桥/昼夜/风貌/预设/导出 → 强杀确认无残留 → 重启 `PID2=9164` 自动草稿真 UI 恢复成功） |
| 进程与日志连续性 | 全程同 `PID=9164` 运行 **0 次重启**，后台 `logcat` 完整记录无早退 |
| 目标错误计数 | **0**（`E/IsleCraft`、`E/IsleCraft3D`、`E/IsleSoundEngine`、`E/IsleCraftPerf`、`AndroidRuntime`、`FATAL EXCEPTION`、`ANR`） |
| 真实空间 UI 交互 | **178 / 183 成功（97.27%）** 零静默调试兜底 + 25 次压测隔离导出/校验操作 |
| 遥测覆盖 | **312 条**状态日志，**23 / 23 类必测事件全命中**（含增桥 `2→3`、演化铭牌、真剖面 ×12、筑境回放起止 ×5/5、静音 ×12、`RawMesh` 同步 ×61、冷启恢复 `azure_isle`、印章 `7/8→8/8`、撤销/重做与全套导出回读） |
| 全负载 `RawMesh` 同步（`n=61`） | 100% 走 `raw_mesh`（平均仅传 **`5.07 / 7`** 脏桶）；高并发压测下 `kotlin_rebuild_ms` 均值 **11.54 ms**、`sdk_upload_ms` 均值 **178.47 ms**、`e2e_update_ms` 均值 **212.21 ms** |
| UI 帧间隔与视图开销 | 30 次 `Choreographer` `ui_frame_interval_ms` 采样中位数 **`27.12 ms`（约 `36.8 Hz`）**、活跃峰值 **`18.05 ms`（`55.4 Hz`）**，静置末段自适应降至 `66 ms` 档节能；`dumpsys gfxinfo` 保持 `5 ViewRootImpl / 43 attached Views / 185.07 kB RenderNode`（注：PICO 空间窗口走原生空间合成管线，标准 Android HWUI 帧计数为 0，故以 `Choreographer` 与视图开销实报） |
| 内存曲线（30 次 `dumpsys meminfo`） | 起始 PSS `248,569 KB` → 结束 PSS `240,156 KB`（峰值 `257,036 KB`，净变化 **`-8,413 KB`**；Native Heap 稳定在 `8.2–10.4 MB`），32 分钟连续运行未观察到持续内存增长 |
| 首中尾 2K 截图核验 | `shot_00m.png`（1.96 MB）/ `shot_15m.png`（1.86 MB）/ `shot_30m.png`（1.84 MB）均已目视复核，三窗布局、孔明灯、引导卡片与渲染画面全程正常 |
