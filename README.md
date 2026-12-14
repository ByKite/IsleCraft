# IsleCraft · 浮岛筑境

**面向 PICO OS 6 的微缩浮岛程序化造景空间应用**（PICO Space Program 2026 参赛作品 · Track 1 Spatial 空间应用创作）。

在共享空间里，一座中式浮空微缩园林悬在眼前。你不需要会 3D 建模：在左侧分层蓝图画板上轻点青石、水道、粉墙、飞檐或翠木，内核会按 12 条三维邻接规则即时推演出石拱桥、悬崖亭阁、连檐马头墙、垂挂瀑布、水面荷叶与月夜暖灯，并把整座浮岛导出为标准 `.obj` / `.stl` 模型或轻量 `.isle.json` 蓝图。

## 空间实景预览（PICO Emulator 6.3.0）

| 烟雨江南 · 白昼垂瀑 | 烟雨江南 · 月夜灯影 |
| :---: | :---: |
| ![烟雨江南白昼](docs/screenshots/01-jiangnan-day.jpg) | ![烟雨江南月夜](docs/screenshots/02-jiangnan-night.jpg) |
| **云中悬阁 · 琥珀暮色** | **双桥水巷 · 12/12 规则与 OBJ 导出** |
| ![云中悬阁暮色](docs/screenshots/03-cloud-pavilions-dusk.jpg) | ![双桥水巷导出](docs/screenshots/04-twin-bridge-export.jpg) |

---

## 核心特性

### 1. 确定性三维邻接造景内核（`islecore`）
- **`10×10×6` 立体建造网格**：支持 6 层叠建，底部自动生出不规则浮岩底锥，悬崖水口自动泄出三股抛物线垂瀑与白沫。
- **12 条实时演化规则**：水岸两栋屋舍间点青石自动拱起石桥，高台独屋或悬崖边缘自动起四角凉亭，相邻屋舍连通起脊并生出马头墙、鸱吻翘尾与瓦楞，水面点缀缺口荷叶与粉红荷苞，临水翠木生出垂柳枝叶，月夜自动点亮八角月洞门、菱形花窗、红灯笼与水面灯影。
- **纯 Kotlin 离线运行**：整套规则不依赖云端推理，零网络延迟，同一份蓝图在任何时刻重建结果完全一致。

### 2. 7 个常驻材质桶合批渲染
空间场景只维护 **7 个常驻 `ModelEntity`**（`ROCK` / `WATER` / `WALL` / `ROOF` / `WOOD` / `FOLIAGE` / `GLOW`），每次落子编辑通过 `MeshResource.replaceWithMeshModel` 原地更新网格缓冲，彻底避免逐体素创建与销毁实体带来的卡顿和内存碎片。

3 套主题（烟雨江南、暮色山城、碧海白岛）× 7 个材质桶预生成 21 张 `64×4` 全局调色板纹理（约 21 KB），配合三盏常驻氛围光（主天光、天空轮廓光、村落暖灯点光源）在白昼、暮色与月夜之间即时切换。

### 3. 三窗协同空间交互
- **中窗（`Form.Volumetric`，1280×1120×1280 dp）**：3D 微缩浮岛主舞台，支持单手空间拖拽旋转、双手缩放、360° 缓转、4 组预设机位（全景 / 平视水巷 / 俯瞰运河 / 仰观浮岩）以及顶部动态铭牌与底部快捷工具栏。
- **左窗（`Form.Planar`，600×860 dp）**：L0–L5 分层建造蓝图画板，空白格会以浅色虚框提示下层 `L(y-1)` 的支撑位置，支持 6 种画笔、同格再点拆除、64 步撤销/重做与实时激活规则计数。
- **右窗（`Form.Planar`，560×860 dp）**：内置 4 座精选预设浮岛（烟雨江南、云中悬阁、双桥水巷、碧海孤灯）、3 风貌 × 3 天光切换、8 张无失败惩罚的「诗意营造卡」（如小桥流水、双桥映亭、孤峰悬阁、灯火水巷，达成条件即点亮朱砂「成境」印章）以及一键导出面板。

### 4. 标准 3D 模型与轻量蓝图导出
- **Wavefront `.OBJ`**：按 7 个材质桶分组（`g` / `usemtl`），导出后可直接导入 Blender 或 Unity 渲染。
- **ASCII `.STL`**：按满宽 10 格约 150 mm 比例导出 7 桶合并渲染网格，可用于 3D 预览与切片前处理。
- **`.isle.json` 蓝图**：仅约 4–5 KB 的稀疏体素与氛围记录，支持本地无损回读复原与二次创作。

---

## 实测基线

详细数据与测试方法见 [docs/BENCHMARK.md](docs/BENCHMARK.md)。以下数值均来自同批次本地 JVM 单测（`2026-12-14T00:58:30Z`，40 次稳态采样，不含实体头显端到端渲染帧耗时）及 **PICO Emulator 6.3.0** 实测：

| 指标 | 实测结果 |
| :--- | :--- |
| 纯 Kotlin 内核单测 | **42 / 42 通过**（`1.196 s`，含零退化三角面、法线单位化、跨预设撤销与冷启动恢复校验） |
| 烟雨江南 JVM 几何重建（13,031 面） | 均值 **1.432 ms** · P95 **2.627 ms**（最大 2.834 ms） |
| 云中悬阁 JVM 几何重建（12,476 面） | 均值 **0.691 ms** · P95 **0.923 ms**（最大 1.992 ms） |
| 双桥水巷 JVM 几何重建（14,557 面） | 均值 **0.839 ms** · P95 **0.971 ms**（最大 1.201 ms） |
| 碧海孤灯 JVM 几何重建（11,132 面） | 均值 **0.582 ms** · P95 **0.797 ms**（最大 1.575 ms） |
| 设备端导出实测 | `twin_bridge_alley.obj` 3.13 MB / `misty_jiangnan.stl` 2.4 MB / `.isle.json` 4.9 KB |
| 30 分钟模拟器长稳压测 | **PASS**（连续 **1,880 s**、同 PID `21963` 零重启、**0 报错**、**255/255** 空间点击 100%、PSS 净变化 `-8,852 KB`，见 [SOAK_SUMMARY.md](soak_evidence/SOAK_SUMMARY.md)） |
| 空间窗口与渲染桶 | 3 窗协同（1 Volumetric + 2 Planar），固定 7 个常驻 `ModelEntity` 桶 |

---

## 架构概览

```text
app/src/main/java/com/bykite/islecraft/
├── islecore/                    # 纯 Kotlin 程序化造景内核（零 Android/SDK 依赖，可独立 JVM 单测）
│   ├── IsleModels.kt            # 10×10×6 网格、6 画笔、7 材质桶、12 规则枚举、空桶安全缓冲
│   ├── MeshAccumulator.kt       # 原始数组网格累加器、法线计算、飞檐屋顶与瓦楞曲面生成
│   ├── IsleGrammarEngine.kt     # 12 条邻接演化规则 + 垂瀑/鸱吻/荷叶灯影/垂藤/月洞门生成
│   ├── IslePresets.kt           # 4 座精选浮岛预设
│   ├── IsleTheme.kt             # 3 风格 × 3 天光色板与三灯光参数
│   ├── PoeticCards.kt           # 8 张诗意营造卡实时评估
│   ├── IsleHistory.kt           # 64 步有界撤销/重做栈
│   └── IsleExporter.kt          # .isle.json / Wavefront .obj / ASCII .stl 编解码
├── spatial/
│   └── IsleDioramaStage.kt      # 7 常驻 ModelEntity 桶、replaceWithMeshModel、空间手势与工具栏
├── ui/
│   ├── IsleDesignTokens.kt      # 东方松墨/青瓷/琥珀/朱砂设计令牌与通用组件
│   ├── LayerBuilderWindow.kt    # 左窗 L0-L5 分层蓝图画板
│   └── CraftGalleryWindow.kt    # 右窗预设/氛围/诗意营造卡/导出面板
├── IsleCraftStore.kt            # 单一状态源 StateFlow 与本地导出/回读调度
├── Main.kt                      # PICO OS 6 三窗容器注册与布局锚定
└── IsleCraftApplication.kt      # 应用入口（调试版按 FLAG_DEBUGGABLE 隔离测试指令）
```

---

## 构建与运行

### 环境要求
- JDK 21
- Android SDK（`compileSdk = 35`，`minSdk = 35`，`arm64-v8a`）
- PICO Spatial SDK `6.3.4`（Gradle 已配置 `maven.picoxr.com` 仓库）
- PICO Emulator `6.3.0` 或 PICO OS 6 空间设备

### 常用命令

```bash
# 运行全部 42 项纯 Kotlin 内核单元测试
./gradlew testDebugUnitTest

# 构建 Debug APK
./gradlew assembleDebug

# 安装并启动到已连接的 PICO Emulator / 设备
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell am start -n com.bykite.islecraft/.LaunchActivity
```

Windows PowerShell 下可直接执行稳定性压测脚本（需独占模拟器或在多会话环境中先持有 `islecraft` 锁；默认在 `emulator-5554` 上连续运行 31 分钟，将压测导出隔离至 `exports/soak/`，并收集日志、内存采样与首尾截图）：

```powershell
powershell -ExecutionPolicy Bypass -File .\scripts\soak_30min.ps1
```

---

## 开源协议

本项目基于 [Apache License 2.0](LICENSE) 开源。
