# IsleCraft · 浮岛筑境

**面向 PICO OS 6 的东方微缩浮岛程序化造景空间应用**（PICO Space Program 2026 参赛作品 · Track 1 Spatial 空间应用创作）。

在共享空间里，一座白墙黛瓦的东方微缩园林浮在眼前。不需要会 3D 建模，也不依赖云端服务：在左侧分层蓝图画板或中央 3D 浮岛上轻点青石、水道、粉墙、飞檐或翠木，纯 Kotlin 规则内核会按 12 条三维邻接建筑语法实时长出带拱券楔石与镂空栏杆的江南石桥、双层飞檐凉亭、马头山墙、三股垂瀑、垂柳与水巷乌篷船。每次落子，顶部 3D 浮空铭牌会弹出 2.5 秒东方印章播报并响起随楼层与连击递增的程序化五声古韵；切入月夜还能看到留白云带、萤火微尘与 5 盏孔明灯伴着暖灯缓升；整座浮岛可一键异步导出带 28 色材质表的 `.obj + .mtl`、紧致二进制 `.stl` 与 `.isle.json` 蓝图，并即时回显体检回执与校验码。

## 空间实景预览（PICO Emulator 6.3.0 · V1.1.0 2K 实拍）

| 开屏首步引导 · 江南四笔与首屏全览 | 烟雨江南 · 白昼搭桥演化与 3D 铭牌 |
| :---: | :---: |
| ![开屏首步引导与江南四笔](docs/screenshots/01-boot-guide.jpg) | ![白昼搭桥演化与铭牌](docs/screenshots/02-jiangnan-day.jpg) |
| **烟雨江南 · 月夜孔明灯与萤火云带** | **云中悬阁 · 暮色山城与悬崖碎岩** |
| ![月夜孔明灯与萤火云带](docs/screenshots/03-jiangnan-night.jpg) | ![云中悬阁暮色山城](docs/screenshots/04-cloud-pavilions-dusk.jpg) |
| **真·建筑分层剖面 · 直穿内部木梁桁条** | **碧海孤灯 · 碧海白岛与半透明水体** |
| ![真建筑分层剖面透视](docs/screenshots/05-true-cutaway.jpg) | ![碧海孤灯白昼水体](docs/screenshots/06-azure-isle-day.jpg) |

| 沉浸赏景 Zen 模式 · 月夜微缩摆件 |
| :---: |
| ![沉浸赏景 Zen 模式](docs/screenshots/07-zen-night.jpg) |

---

## 核心特性（V1.1.0）

### 1. 原创东方三维邻接内核（`islecore`）与插件化语法注册表
- **`10×10×6` 立体体素与 12 条核心语法**：水岸屋舍间点青石自动拱起带楔石与镂空石栏的江南石桥；高台或崖边自动起双层飞檐凉亭；相邻屋舍连通起脊并生出马头山墙、鸱吻翘尾与瓦楞；底层悬崖带碎岩并从水口泄出三股抛物线垂瀑；水面点缀缺口荷叶、粉红荷苞与微型木质乌篷船，临水翠木自动长成 1.22× 垂柳；月夜自动点亮八角月洞门、菱形花窗、廊檐红灯与水面灯影。
- **真·建筑剖面（`preserveUpperAdjacency`）**：开启分层剖面（`L0–L5`）时保留上层体素邻接判定，不会在切口错误生成屋顶，而是剔除内墙并直接露出室内承重木梁桁条与穿堂水巷。
- **插件化第 13+ 条规则扩展**：开放 `IsleRuleExtension` 契约与线程安全 `IsleRuleRegistry`，内置 `CourtyardPaifangRule`（水巷牌坊）参考实现，无需改动主渲染或 UI 代码即可扩展自定义东方语法。
- **程序化旋律五声古韵**：`PentatonicSynth` 零外部音频包，实时合成 44.1 kHz 单声道五声波形，按楼层高度与连续落子连击自动升阶并叠加入门空间混响；`IsleSoundEngine` 维护 32 项 LRU 音频缓存与和弦防过载保护，单 `AudioTrack` 复用，退后台自动释放。

### 2. 52 字节 PBR `RawMesh` + Dirty-Bucket 与 2D 程序化纹理管线
- **全程序 2D PBR 纹理与后台预热**：不依赖外部贴图包，针对三套风貌（烟雨江南 / 暮色山城 / 碧海白岛）程序生成 7 张 `64×32` 四色带 PBR 纹理图集（石纹、水面波纹、粉墙灰泥、青瓦楞、木纹、叶脉、灯笼暖晕）及 5 张羽化 Alpha FX 贴图，并在 `IsleCraftApplication.onCreate()` 启动后台守护线程预热像素缓冲，规避冷启动主线程阻塞。
- **52 字节交错 `RawMesh` + Dirty-Bucket 上传**：7 个常驻材质桶与 9 个常驻氛围 VFX 实体（含定位光框、双层留白云带、月夜柔晕、萤火微尘、5 盏缓升孔明灯、瀑布水雾等）在舞台初始化时一次性分配，运行时不逐格新建销毁。几何更新采用 52 字节交错布局（`POSITION + NORMAL + 正交 TANGENT + UV0 + 归一化纯白 COLOR`），既消除 PBR 法线色偏，又配合内容哈希跳过未变材质桶（落子搭桥仅更新 `4/7` 桶），在模拟器受控 A/B 实测中比传统 `MeshModel` 上传提速 **3.1×–3.9×**，异常时自动降级回退。
- **舒适空间镜头与自适应节拍**：支持锁滚转角阻尼惯性旋转、280 ms 镜头插值切换，以及交互期 `33 ms` / 静置期 `66 ms` 自适应动画节拍。

### 3. 三窗深度协同、江南四笔引导与灵感一笔
- **中窗（`Form.Volumetric`，1280×1120×1280 dp）**：3D 微缩浮岛舞台，支持单手空间拖拽旋转、双手缩放、360° 缓转、4 组机位、中窗 `detectSpatialTapGesture` 直接点岛落子 / 切天光双模、单行 8 键胶囊工具条（展开剖面时动态弹出 `L0–L5` 上下文滑条）以及一键隐藏辅助控件的「赏景（Zen）」模式。
- **左窗（`Form.Planar`，600×860 dp）**：通透墨玉毛玻璃 `L0–L5` 精准分层画板，开屏内置「江南四笔」渐进式上手引导（首步亮框 `(4,4)`「桥+」与中窗 3D 金色光框实时对齐），支持悬停预瞄联动 3D 光框、64 步完整快照撤销/重做以及 3.5 秒两段式「清空」防误触。
- **右窗（`Form.Planar`，560×860 dp）**：四个页签各自维护独立滚动位置。首屏零滚动直出 5 座预设浮岛（烟雨江南、云中悬阁、双桥水巷、碧海孤灯、素岩初境白板）、3 套风貌与 3 种天光；内置「一键 5 秒筑境生长回放」、8 张可点击触发「灵感一笔」定位推荐的诗意营造卡、实时计数的 12 规则图鉴，以及带剪贴板校验码复制和可折叠开发遥测抽屉的异步导出面板。

### 4. 全彩 `.OBJ + .MTL`、紧致 Binary `.STL` 与独立外部拓扑审计
- **设备端无阻塞导出**：异步写入带 28 色调子带材质表的 `.OBJ + .MTL`（流式输出）、较 V1.0 ASCII 体积缩减 **72%** 的 150 mm 展示比例 **Binary `.STL`** 渲染网格（用于 3D 预览与切片前检视），以及带原子 `.tmp` 落盘与自动草稿隔离的 `.isle.json` 稀疏蓝图。
- **外部独立验证**：附零 Kotlin 依赖的 Python 审计脚本 [`scripts/audit_exports.py`](scripts/audit_exports.py)，直接校验导出的顶点、面数、材质引用、二进制字节数与法线合法性，报告归档于 [`docs/EXPORT_AUDIT_REPORT.md`](docs/EXPORT_AUDIT_REPORT.md)。

---

## 实测基线（V1.1.0）

详细测试方法、A/B 原始对照与日志证据见 [`docs/BENCHMARK.md`](docs/BENCHMARK.md)。本地 JVM 计算、模拟器端到端上传与 Android UI 线程采样严格分列报告，不含实体头显帧率声明：

| 指标 | V1.1.0 实测结果 |
| :--- | :--- |
| 纯 Kotlin 内核单测（`2026-12-14T08:54:54Z`） | **81 / 81 通过**（`2.696 s`，覆盖 12 核心规则、插件规则注册表、`preserveUpperAdjacency` 真剖面、江南四笔与灵感一笔、旋律混响五声 PCM、流式 OBJ/MTL 与 Binary STL、草稿原子隔离与跨进程恢复） |
| 本地 JVM 稳态几何重建（40 次采样） | 烟雨江南 **1.564 ms**（13,689 面，P95 2.635 ms）· 云中悬阁 **1.430 ms**（13,386 面）· 双桥水巷 **2.064 ms**（15,401 面）· 碧海孤灯 **1.247 ms**（12,032 面） |
| 模拟器 A/B 上传对比（52B `RawMesh` vs `MeshModel`） | 搭桥落子（`dirty=4/7`）：`RawMesh` 稳态 10 次均值 **91.65 ms**（20 次均值 `110.12 ms`，最低 `68.36 ms`）vs `MeshModel` **355.42 ms**（中位数 `311.56 ms`）；全量 `7/7` 切换 **136.54 ms** vs **470.67 ms**，上传加速 **3.1×–3.9×** |
| 外部独立导出审计（[`EXPORT_AUDIT_REPORT.md`](docs/EXPORT_AUDIT_REPORT.md)） | **PASS**（APK `A10CA5C1...`）：`misty_jiangnan.obj` 2.95 MB（30,251 顶点 / 13,689 面 / 7 分组 24 子带，0 缺陷）+ `.mtl`（35 材质）· Binary `.stl` **684,534 B**（精确 `84+50×13689`，缩减 72%，`123.62×122.33×126.88 mm`）· `.isle.json` 5,088 B（`ISLE-DA637BEE`） |
| 31 分钟真 UI 长稳压测（[`SOAK_SUMMARY.md`](soak_evidence/SOAK_SUMMARY.md)） | **PASS**（连续 **1,934 s**、Suite A 零调试黄金路径 + 强杀恢复通过、同 `PID=9164` 零重启、**0 报错 / 0 ANR**、真实 UI 点击 **178/183（97.27%）**、**23/23** 遥测全命中、`Choreographer` UI 帧间隔中位数 `27.12 ms` / 活跃峰值 `18.05 ms`、PSS `248,569 → 240,156 KB` 净变化 **`-8,413 KB`**） |

---

## 架构解耦与模块目录

```text
app/src/main/java/com/bykite/islecraft/
├── islecore/                    # 纯 Kotlin 内核（零 Android / SDK 依赖，可独立 JVM 秒级单测）
│   ├── IsleModels.kt            # 10×10×6 网格、6 画笔、7 材质桶、12 核心规则枚举与内容哈希
│   ├── MeshAccumulator.kt       # 原始数组网格累加器、单位法线、曲面飞檐与镂空几何工具
│   ├── IsleGrammarEngine.kt     # 12 核心三维邻接语法、真建筑剖面、细部几何与扩展规则调度
│   ├── IsleRuleRegistry.kt      # 插件化 IsleRuleExtension / IsleRuleRegistry 与水巷牌坊参考实现
│   ├── IsleEvolutionDiff.kt     # 落子结构 Diff、3D 铭牌播报与五声音效映射
│   ├── FirstBridgeGuide.kt      # 开屏首桥与桥下水基守卫状态机
│   ├── IsleInspirationAdvisor.kt# 「江南四笔」新手引导与「灵感一笔」单步演化推演器
│   ├── IsleTimelapse.kt         # 5 秒逐层筑境生长回放序列
│   ├── IsleAmbientMeshes.kt     # 9 类常驻氛围/定位/光柱/水面涟漪低面数合批网格
│   ├── PentatonicSynth.kt       # 纯 Kotlin 零外部文件旋律混响五声 PCM16 合成器
│   ├── IslePresets.kt           # 5 座浮岛预设（含白板「素岩初境」）
│   ├── IsleTheme.kt             # 3 风貌 × 3 天光色板、28 色带与四灯光照参数
│   ├── PoeticCards.kt           # 8 张诗意营造卡实时评估
│   ├── IsleHistory.kt           # 64 步有界完整快照撤销/重做栈
│   └── IsleExporter.kt          # 流式 .obj+.mtl、紧致 Binary .stl、原子 .isle.json 与体检报告
├── audio/
│   └── IsleSoundEngine.kt       # 单例 AudioTrack、32 项 LRU 缓存、暖机与退后台自动释放
├── perf/
│   └── IsleFrameMonitor.kt      # 零分配 Choreographer UI 帧间隔环形缓冲遥测
├── spatial/
│   ├── IsleProceduralTextures.kt# 7×(64×32) 四色带 2D PBR 图集 + 5 FX 贴图 + 后台线程预热
│   └── IsleDioramaStage.kt      # 52B RawMesh + Dirty-Bucket、9 常驻 VFX、锁滚转镜头与空间交互
├── ui/
│   ├── IsleDesignTokens.kt      # 墨玉毛玻璃视觉令牌与通用组件
│   ├── LayerBuilderWindow.kt    # 左窗分层画板、江南四笔、悬停光框联动与两段式清空
│   └── CraftGalleryWindow.kt    # 右窗独立滚动四页签、灵感一笔、异步导出与可折叠遥测抽屉
├── IsleCraftStore.kt            # 单一状态源 StateFlow、自动草稿隔离与异步导出调度
├── Main.kt                      # PICO OS 6 三窗容器注册与布局锚定
├── LaunchActivity.kt            # 应用入口 Activity
└── IsleCraftApplication.kt      # 后台 PBR 像素预热、生命周期回收与调试版指令隔离
```

---

## 二次开发：5 分钟用插件接口接入第 13 条建筑语法

在 V1.1.0 中，新增一条自定义建筑语法**不需要修改 `IsleModels.kt`、`IsleGrammarEngine.kt` 或任何 3D 渲染与 UI 代码**。只需实现 `IsleRuleExtension` 接口并注册到 `IsleRuleRegistry`，引擎就会自动调度几何生成、合并进 7 材质桶并同步支持 `.OBJ + .MTL` 与 Binary `.STL` 导出。

仓库内 [`IsleRuleRegistry.kt`](app/src/main/java/com/bykite/islecraft/islecore/IsleRuleRegistry.kt) 已附带完整可运行的第 13 条规则参考实现 `CourtyardPaifangRule`（水巷牌坊：两栋同层粉墙屋夹道且上方无遮挡的石巷自动立起雕木飞檐牌坊）：

### 第 1 步：实现 `IsleRuleExtension`

```kotlin
object MyLanternArchRule : IsleRuleExtension {
    override val spec = RuleExtensionSpec(
        id = "my_lantern_arch",
        titleZh = "水巷牌坊",
        descZh = "两栋同层粉墙屋夹道且上方开敞的青石格自动立起木构牌坊",
        headlineZh = "「水巷牌坊 · 门阙初立」",
        detailZh = "两户粉墙相夹的石巷间，自动立起雕木飞檐牌坊。",
        soundCue = SoundCue.ROOF_EAVE,
    )

    override fun apply(ctx: RuleEvalContext): Int {
        val grid = ctx.grid
        val s = ctx.cellSize
        var count = 0
        for (y in 0 until grid.height) {
            for (z in 0 until grid.depth) {
                for (x in 0 until grid.width) {
                    if (grid.get(x, y, z) != CellType.STONE) continue
                    if (grid.get(x, y + 1, z) != CellType.EMPTY) continue
                    val housesX = grid.get(x - 1, y, z) == CellType.HOUSE &&
                        grid.get(x + 1, y, z) == CellType.HOUSE
                    if (!housesX) continue

                    val cx = (x - 4.5f) * s
                    val baseY = y * s + 0.54f * s
                    val cz = (z - 4.5f) * s
                    ctx.addPrism(MaterialBucket.WOOD, cx - 0.34f * s, baseY, cz, 0.036f * s, baseY + 0.62f * s, 0.030f * s, sides = 6, u = 0.18f)
                    ctx.addPrism(MaterialBucket.WOOD, cx + 0.34f * s, baseY, cz, 0.036f * s, baseY + 0.62f * s, 0.030f * s, sides = 6, u = 0.18f)
                    ctx.addCenteredBox(MaterialBucket.WOOD, cx, baseY + 0.58f * s, cz, 0.40f * s, 0.036f * s, 0.045f * s, u = 0.48f)
                    ctx.addFrustum(MaterialBucket.ROOF, cx, baseY + 0.63f * s, cz, 0.47f * s, 0.14f * s, baseY + 0.77f * s, 0.34f * s, 0.04f * s, u = 0.15f, topU = 0.76f)
                    count++
                }
            }
        }
        return count
    }
}
```

### 第 2 步：注册并在 JVM 上 2 秒内完成验证

```kotlin
IsleRuleRegistry.register(CourtyardPaifangRule) // 或注册自定义 MyLanternArchRule
val result = IsleGrammarEngine.build(grid)
val triggered = result.metrics.extensionRuleCounts["courtyard_paifang"] ?: 0
```

运行 `./gradlew testDebugUnitTest`（内置单测 #40 已完整覆盖 `CourtyardPaifangRule` 的触发与上层防穿模守卫），约 2–3 秒即可确认计数、法线单位化与零退化三角面全部成立。

---

## 构建与运行

### 环境要求
- JDK 21
- Gradle `8.13` + Android Gradle Plugin `8.13.2`
- Android SDK（`compileSdk = 35`，`minSdk = 35`，`arm64-v8a`）
- PICO Spatial SDK `6.3.4`（Gradle 已配置 `maven.picoxr.com` 仓库）
- PICO Emulator `6.3.0` 或 PICO OS 6 空间设备

### 常用命令

```bash
# 运行全部 81 项纯 Kotlin 内核单元测试
./gradlew testDebugUnitTest

# 构建 Debug 与 Release APK
./gradlew assembleDebug assembleRelease

# 安装并启动到已连接的 PICO Emulator / 设备
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell am start -n com.bykite.islecraft/.LaunchActivity
```

Windows PowerShell 下可直接复现 31 分钟真 UI 长稳压测与独立导出拓扑审计：

```powershell
# 31 分钟真 UI 稳定性压测（需独占 emulator-5554，结果输出至 soak_evidence/）
powershell -ExecutionPolicy Bypass -File .\scripts\soak_30min.ps1

# 独立 Python 导出拓扑与二进制格式审计
python .\scripts\audit_exports.py --dir .\export_audit\pulled --out .\docs\EXPORT_AUDIT_REPORT.md
```

---

## 开源协议

本项目基于 [Apache License 2.0](LICENSE) 开源。
