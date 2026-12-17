# 浮岛筑境 IsleCraft · 晚渡

**提起一座桥，让乌篷船穿过你的水乡。**

PICO Space Program 2026 · Spatial 空间应用创作。V2.0.1 面向 PICO OS 6 共享空间，支持眼手和手柄。岛上的建筑、树木、驳岸和灯影都由本地规则生成。无需联网、账号或外部模型。

![晚渡的水巷与石拱桥](docs/screenshots/v201-town.jpg)

## 第一次上岛

1. 看向桥上的浮灯，捏住向上提，直到乌篷船能从桥下穿过。船到渡口时，岸边的窗户会亮起。点「折返」让它回来。
2. 从上游一侧青石岸沿水面横拖到对岸，再把新桥提起来。想转动整座岛，可以从远离桥头的空处拖动。
3. 试试「撤销」。也可以保留低桥，点「开河」，从桥上游向右划过青石地，绕过桥再接回下游。遇到红色提示就沿原路退回，避开房屋和桥头。
4. 打开「图纸」进入分层搭建，或在右窗换一座岛。草稿和手动导出的蓝图分别保存。旧版蓝图可导入，新水路蓝图包含桥高和两端渡口，建议在新版打开。

| 两岸之间 | 开河绕行 |
| --- | --- |
| ![提起第二座桥](docs/screenshots/v201-bridge.jpg) | ![俯瞰绕行水路](docs/screenshots/v201-river.jpg) |

## 从手势到水巷

```text
捏合与拖动 → 判断起点、方向和行程 → 提桥、搭桥、开河或转岛
                                     ↓
分层画板 → 岛屿网格与历史记录 → 建筑与岸线生成 → 空间舞台
                     ↓                  ↓
             蓝图保存与恢复        航线、灯影和行人
```

- 相邻的房屋可以共用屋脊。青石地挖成水道后，门面、临水栏杆和树木会随之变化。船能否通过取决于桥下净空和连通水面。
- 开河时优先复用未变化的建筑。手势停在有效河段时，后台计算河岸，舞台逐帧准备备用网格。松手后才提交编辑，取消或切换场景会丢弃预览。
- 可导出带材质的 OBJ、二进制 STL 或可编辑的 JSON 蓝图。STL 使用渲染网格，打印前请另行检查水密性与壁厚。

## 架构解耦与模块目录

```text
app/src/main/java/com/bykite/islecraft/
├── islecore/                    # 纯 Kotlin 内核（零 Android / SDK 依赖，可独立 JVM 秒级单测）
│   ├── IsleModels.kt            # 10×10×6 网格、6 画笔、7 材质桶、12 核心规则枚举与内容哈希
│   ├── MeshAccumulator.kt       # 原始数组网格累加器、单位法线、曲面飞檐与镂空几何工具
│   ├── IsleGrammarEngine.kt     # 12 核心三维邻接语法、真建筑剖面、细部几何与扩展规则调度
│   ├── IsleRuleRegistry.kt      # 插件化 IsleRuleExtension / IsleRuleRegistry 与水巷牌坊参考实现
│   ├── IsleEvolutionDiff.kt     # 落子结构 Diff、3D 铭牌播报与五声音效映射
│   ├── Canal.kt                # 航线、桥高、开河笔画和折返
│   ├── GripIntent.kt           # 提桥、跨岸与旋转意图判别
│   ├── PreparedRiver.kt        # 绑定初始网格和编辑目标的河道预览
│   ├── SceneStartup.kt         # 启动内存检查和前台等待
│   ├── FirstBridgeGuide.kt      # 旧预设首桥与桥下水基守卫状态机
│   ├── IsleInspirationAdvisor.kt# 「江南四笔」新手引导与「灵感一笔」单步演化推演器
│   ├── IsleTimelapse.kt         # 5 秒逐层筑境生长回放序列
│   ├── IsleAmbientMeshes.kt     # 9 类常驻氛围/定位/光柱/水面涟漪低面数合批网格
│   ├── PentatonicSynth.kt       # 纯 Kotlin 零外部文件旋律混响五声 PCM16 合成器
│   ├── IslePresets.kt           # 6 座浮岛预设（含「晚渡」和「素岩初境」）
│   ├── IsleTheme.kt             # 3 风貌 × 3 天光色板、28 色带与四灯光照参数
│   ├── PoeticCards.kt           # 8 张诗意营造卡实时评估
│   ├── IsleHistory.kt           # 64 步有界完整快照撤销/重做栈
│   └── IsleExporter.kt          # 流式 .obj+.mtl、紧致 Binary .stl、原子 .isle.json 与体检报告
├── audio/
│   └── IsleSoundEngine.kt       # 单例 AudioTrack、32 项 LRU 缓存、暖机与退后台自动释放
├── perf/
│   └── IsleFrameMonitor.kt      # 零分配 Choreographer UI 帧间隔环形缓冲遥测
├── spatial/
│   ├── IsleProceduralTextures.kt# 7×(128×64) 四色带 2D PBR 图集 + 5 FX 贴图 + 后台线程预热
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

从 V1.1.0 起，新增一条自定义建筑语法**不需要修改 `IsleModels.kt`、`IsleGrammarEngine.kt` 或任何 3D 渲染与 UI 代码**。只需实现 `IsleRuleExtension` 接口并注册到 `IsleRuleRegistry`，引擎就会自动调度几何生成、合并进 7 材质桶并同步支持 `.OBJ + .MTL` 与 Binary `.STL` 导出。

仓库内 [`IsleRuleRegistry.kt`](app/src/main/java/com/bykite/islecraft/islecore/IsleRuleRegistry.kt) 已附带完整可运行的第 13 条规则参考实现 `CourtyardPaifangRule`（水巷牌坊：两栋同层粉墙屋夹道且上方无遮挡的石巷自动立起雕木飞檐牌坊）：

### 第 1 步　实现 `IsleRuleExtension`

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

### 第 2 步　注册并在 JVM 上验证

```kotlin
IsleRuleRegistry.register(CourtyardPaifangRule) // 或注册自定义 MyLanternArchRule
val result = IsleGrammarEngine.build(grid)
val triggered = result.metrics.extensionRuleCounts["courtyard_paifang"] ?: 0
```

运行 `./gradlew testDebugUnitTest`（内置单测 #40 已完整覆盖 `CourtyardPaifangRule` 的触发与上层防穿模守卫），检查计数、法线单位化与零退化三角面全部成立。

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
./gradlew testDebugUnitTest testReleaseUnitTest assembleRelease
```

默认应用 ID 为 `com.bykite.islecraft`，版本码 5。标准 Release 产物位于 `app/build/outputs/apk/release/app-release-unsigned.apk`，安装前需要签名。调试广播只在可调试构建中注册。

若设备已有旧版本，建议单独构建预览包，保留原应用和数据。

```bash
./gradlew -PislePreview=true assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell am start -n com.bykite.islecraft.preview/com.bykite.islecraft.LaunchActivity
```

预览包和正式包使用不同的存储目录。切勿卸载旧应用来绕过签名不匹配。历史 `soak_evidence`、`export_audit`、V1 验收脚本及其报告保留作旧版基线，旧脚本的安装目标是原包名。

---

## 开源协议

本项目基于 [Apache License 2.0](LICENSE) 开源。
