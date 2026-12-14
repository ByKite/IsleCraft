# IsleCraft · 浮岛筑境

**面向 PICO OS 6 的东方微缩浮岛程序化造景空间应用**（PICO Space Program 2026 参赛作品 · Track 1 Spatial 空间应用创作）。

在共享空间里，一座白墙黛瓦的中式浮空微缩园林悬停在眼前。不用懂 3D 建模，也不依赖云端推理：在左侧分层蓝图画板或中央 3D 浮岛上轻点青石、水道、粉墙、飞檐或翠木，纯 Kotlin 规则内核会按 12 条三维邻接语法实时长出石拱桥、悬崖凉亭、马头墙、垂挂瀑布与水面荷叶；顶部 3D 浮空铭牌会同步弹出 2.5 秒东方印章播报并响起程序化五声古韵拟音，切入月夜还能看到留白云带与 5 盏孔明灯伴着暖灯缓升，整座浮岛可一键导出带体检回执的标准 `.obj` / `.stl` 与 `.isle.json` 蓝图。

## 空间实景预览（PICO Emulator 6.3.0）

| 烟雨江南 · 白昼演化与 3D 定位光框 | 烟雨江南 · 月夜云环与孔明灯 |
| :---: | :---: |
| ![白昼演化与定位光框](docs/screenshots/01-jiangnan-day.jpg) | ![月夜孔明灯](docs/screenshots/02-jiangnan-night.jpg) |
| **分层剖面透视 · 直穿内部水巷回廊** | **云中悬阁暮色云带 · 活态 12 规则图鉴** |
| ![分层剖面透视](docs/screenshots/03-layer-cutaway.jpg) | ![暮色云带与规则图鉴](docs/screenshots/04-cloud-pavilions-rules.jpg) |
| **一键 5 秒筑境生长回放** | **双桥水巷月夜群灯 · 导出体检回执** |
| ![筑境生长回放](docs/screenshots/05-timelapse-growth.jpg) | ![双桥水巷导出体检](docs/screenshots/06-twin-bridge-export.jpg) |

---

## 核心特性

### 1. 原创东方三维邻接造景内核（`islecore`）与实时语法播报
- **`10×10×6` 立体建造网格与 12 条演化语法**：水岸两栋屋舍间点青石自动拱起江南石桥，高台或悬崖边自动起四角凉亭，相邻屋舍连通起脊并生出马头山墙、鸱吻翘尾与瓦楞，底岩水口自动泄出三股抛物线垂瀑与泡沫，水面生出缺口荷叶与粉红荷苞，临水翠木自动长成垂柳，月夜自动点亮八角月洞门、菱形花窗、红灯笼与水面灯影。
- **实时语法 Diff 与 3D 铭牌播报**：每次落子或删除都会计算前后结构差值（如 `遇水成桥 +1`、`临崖起亭 +1`、`悬崖垂瀑 +1`、`印章解锁`），在中央 `SpatialView` 顶部浮空铭牌上展示 2.5 秒东方印章提示（例如 `「遇水成桥 · 石拱已成」`）。
- **纯 Kotlin 零外部文件五声古韵拟音**：内置 `PentatonicSynth` 实时合成 44.1 kHz 单声道五声音阶波形（青石清叩、古琴泛音、水滴叮咚、编钟清响、月夜风铃、成境和弦），仅复用单个流式 `AudioTrack` 并在退后台自动释放，支持一键静音，单测校验全波形零 NaN 且峰值不削波（`peak ≤ 0.92`）。

### 2. 7 材质桶 + 3 常驻氛围/定位实体的常驻合批架构
空间场景在 `DioramaSceneHolder.create()` 一次性预分配 **7 个常驻材质桶**（`ROCK` / `WATER` / `WALL` / `ROOF` / `WOOD` / `FOLIAGE` / `GLOW`）与 **3 个轻量常驻辅助实体**（3D 施工定位光框、2 片环岛留白云带、月夜专属 5 盏升腾孔明灯），在 `disposeAll()` 统一释放。

落子编辑与剖面切换仅原地调用 `MeshResource.replaceWithMeshModel` 更新顶点和索引缓冲；云带漂移、孔明灯缓升与月夜暖灯呼吸只修改 `TransformComponent` 和灯光强度，避免运行时逐体素或逐帧创建销毁 ECS 实体（31 分钟模拟器压测未观察到持续内存增长）。3 套风貌 × 7 桶预生成 21 张 `64×4` 全局调色板纹理（约 21 KB），搭配三盏常驻氛围光即时切换白昼、暮色与月夜。

### 3. 三窗深度协同、15 秒首桥引导与空间专属交互
- **开屏 15 秒首桥零门槛引导**：首次进入默认「烟雨江南」时，施工焦点自动停在 `L1 院落廊桥`、画笔预选「青石」，左窗 `(4,4)` 跨水格以琥珀色「桥+」高亮、中窗 3D 施工光框与顶部铭牌同步提示「在水道上落一格青石」；首落跨水即刻生成第 3 座石拱桥并自动撤除提示，让陌生体验者无需口头讲解也能在 15 秒内亲手触发规则演化（首次筑境回放结束若尚未建桥也会自动复归该焦点）。
- **中窗（`Form.Volumetric`，1280×1120×1280 dp）**：3D 微缩浮岛主舞台，支持单手空间拖拽旋转、双手缩放、360° 缓转、4 组机位（全景 / 平视水巷 / 俯瞰运河 / 仰观浮岩），并接入 `detectSpatialTapGesture` 实现**中窗直接点岛落子 / 切天光双模**，以及**3D 施工定位光框**与**「分层剖面透视（`L0–L5`）」**立体剖切，让你在空间里直接看穿内部水巷、月洞门与桥基结构。
- **左窗（`Form.Planar`，600×860 dp）**：`L0–L5` 精准分层蓝图画板，与中窗 3D 定位光框和剖面开关实时联动；空白格用浅框标出下层支撑位，支持 6 种画笔、同格再点拆除与 64 步完整快照撤销/重做。
- **右窗（`Form.Planar`，560×860 dp）**：四大页签覆盖 4 座精选预设浮岛（烟雨江南、云中悬阁、双桥水巷、碧海孤灯）、**「一键 5 秒筑境生长回放」**（随时可中断）、8 张无失败惩罚的「诗意营造卡」、**「活态 12 规则图鉴」**（实时触发计数与新点亮徽章）及导出体检面板。

### 4. 标准 3D 导出与专业级体检回执
- 导出 **7 分组 Wavefront `.OBJ`**（适合直接进 Blender / Unity 二次渲染）、**按满宽 10 格约 150 mm 比例缩放的 ASCII `.STL` 渲染网格**（用于 3D 预览与切片前处理）及约 5 KB 的 **`.isle.json` 稀疏蓝图**（支持清空与冷启动跨进程无损恢复）。
- 每次导出后，界面与日志同步回显**导出体检回执**：精确顶点数、三角面数、150 mm 比例包围盒尺寸（`W × D × H mm`）、7 材质分组面数明细与可分享的 CRC32 蓝图校验码（`ISLE-XXXXXXXX`）。

---

## 实测基线

详细方法、端到端埋点与日志证据见 [docs/BENCHMARK.md](docs/BENCHMARK.md)。以下数据严格区分本地 JVM 计算与 **PICO Emulator 6.3.0** 端到端实测，不含实体头显帧率声明：

| 指标 | 实测结果 |
| :--- | :--- |
| 纯 Kotlin 内核单测（`2026-12-14T05:08:59Z`） | **65 / 65 通过**（`1.231 s`，覆盖 12 规则计数守恒、语法 Diff、15 秒首桥引导状态机、分层剖面、筑境回放、五声 PCM 防削波、撤销状态一致性、常驻辅助网格与导出包围盒） |
| 四预设本地 JVM 稳态重建（40 次采样） | 烟雨江南 **0.868 ms**（13,031 面，P95 1.041 ms）· 云中悬阁 **0.739 ms**（12,476 面）· 双桥水巷 **0.881 ms**（14,557 面）· 碧海孤灯 **0.586 ms**（11,132 面） |
| 模拟器端到端网格同步（`I/IsleCraft3D`，`n=103`） | 模拟器 ARM 重建均值 **10.92 ms**（P95 25.75 ms）· 7 桶 `sdk_upload_ms` 均值 **162.08 ms**（P95 326.86 ms）· `e2e_update_ms` 均值 **180.92 ms**（P95 351.67 ms） |
| 设备端导出体检 | `twin_bridge_alley.obj` 3.06 MB（`129.7×115.2×114.6 mm` / `ISLE-6E45913F`）· `misty_jiangnan.stl` 2.42 MB · `.isle.json` 5.0 KB（`ISLE-A725B400`） |
| 31 分钟模拟器长稳压测 | **PASS**（连续 **1,881 s**、同 PID `20271` 零重启、**0 报错**、**170/171** 空间点击 99.42%、**20/20** 遥测全命中、PSS 净变化 `-15,400 KB`，见 [SOAK_SUMMARY.md](soak_evidence/SOAK_SUMMARY.md)） |
| 空间常驻实体结构 | 3 窗协同（1 Volumetric + 2 Planar），固定 7 个材质桶 + 3 个常驻辅助实体（光框/云带/孔明灯），运行时零新建销毁 |

---

## 架构解耦与模块目录

整个工程按“纯 Kotlin 规则与音频计算层 / 单一状态层 / 空间 3D 舞台层 / Compose 平面交互层”四层解耦。其中 `islecore` 与 Android 和 PICO Spatial SDK 完全隔离，改动建筑规则或声音波形只需 `1–2 秒` 即可在本地 JVM 上跑完 65 项单测验证，不需要每改一行就重启模拟器。

```text
app/src/main/java/com/bykite/islecraft/
├── islecore/                    # 纯 Kotlin 内核（零 Android / SDK 依赖，可独立 JVM 单测）
│   ├── IsleModels.kt            # 10×10×6 网格、6 画笔、7 材质桶、12 规则枚举、空桶安全缓冲
│   ├── MeshAccumulator.kt       # 原始数组网格累加器、单位法线计算、飞檐屋顶与瓦楞曲面生成
│   ├── IsleGrammarEngine.kt     # 12 条邻接演化规则、分层剖面裁剪 build(grid, maxLayer) 与细部几何
│   ├── IsleEvolutionDiff.kt     # 落子前后语法结构 Diff、EvolutionToast 与五声音效映射
│   ├── FirstBridgeGuide.kt      # 开屏 15 秒首桥引导状态机（默认聚焦 L1 跨水格，首桥后自动撤除）
│   ├── IsleTimelapse.kt         # 5 秒逐层筑境生长回放帧序列生成（自动跳过空阶段）
│   ├── IsleAmbientMeshes.kt     # 3D 定位光框、留白云带与孔明灯低面数合批网格
│   ├── PentatonicSynth.kt       # 纯 Kotlin 零外部文件五声音阶 PCM16 合成器（防削波包络）
│   ├── IslePresets.kt           # 4 座精选浮岛预设
│   ├── IsleTheme.kt             # 3 风貌 × 3 天光色板与三盏氛围光参数
│   ├── PoeticCards.kt           # 8 张诗意营造卡实时评估
│   ├── IsleHistory.kt           # 64 步有界完整快照撤销/重做栈
│   └── IsleExporter.kt          # .isle.json / .obj / .stl 编解码、150 mm 体检报告与 CRC32 校验码
├── audio/
│   └── IsleSoundEngine.kt       # 单例复用流式 AudioTrack 守护线程，退后台自动释放
├── spatial/
│   └── IsleDioramaStage.kt      # 7 材质桶 + 3 常驻氛围/定位实体、空间直点、铭牌演化播报与 E2E 埋点
├── ui/
│   ├── IsleDesignTokens.kt      # 松墨/青瓷/琥珀/朱砂视觉令牌与通用组件
│   ├── LayerBuilderWindow.kt    # 左窗 L0–L5 分层蓝图、剖面开关与 3D 光框联动
│   └── CraftGalleryWindow.kt    # 右窗预设/筑境回放/诗意营造/12 规则图鉴/导出体检回执
├── IsleCraftStore.kt            # 单一状态源 StateFlow、剖面/回放渲染隔离与导出调度
├── Main.kt                      # PICO OS 6 三窗容器注册与布局锚定
└── IsleCraftApplication.kt      # 应用生命周期回收与调试版指令入口（按 FLAG_DEBUGGABLE 隔离）
```

---

## 二次开发：5 分钟为 `islecore` 新增第 13 条建筑语法

由于 `IsleDioramaStage` 只消费 `IsleBuildResult` 产出的 7 个材质桶和 `IsleMetrics.ruleCounts`，新增一条东方建筑演化规则**完全不用改任何 3D 渲染或 UI 代码**——规则计数会自动出现在右侧「规则图鉴」，演化事件会自动弹出在中央 3D 浮空铭牌并触发五声拟音。

下面以新增「**水巷牌坊（`COURTYARD_PAIFANG`）**」（两栋粉墙屋夹道时，在中间青石格自动立起三间木构牌坊）为例：

### 第 1 步：在 `IsleModels.kt` 注册规则枚举与计数

```kotlin
// app/src/main/java/com/bykite/islecraft/islecore/IsleModels.kt
enum class EvolutionRule(val titleZh: String, val descZh: String) {
    // ... 既有 12 条规则
    COURTYARD_PAIFANG("水巷牌坊", "两栋粉墙屋夹道时在中间青石格自动立起木构牌坊"),
}

// 在 IsleMetrics 数据类末尾追加默认值字段
val paifangCount: Int = 0,
```

### 第 2 步：在 `IsleGrammarEngine.kt` 编写邻接判定与几何输出

```kotlin
// app/src/main/java/com/bykite/islecraft/islecore/IsleGrammarEngine.kt
// 1) 在 evaluate(grid) 中新增 var paifangCount = 0，并在处理非桥梁、非亭台的 CellType.STONE 时判定：
val houseEW = grid.get(x - 1, y, z) == CellType.HOUSE && grid.get(x + 1, y, z) == CellType.HOUSE
val openNS = grid.get(x, y, z - 1) != CellType.HOUSE && grid.get(x, y, z + 1) != CellType.HOUSE
if (houseEW && openNS) {
    // 复用既有木构与瓦顶材质桶，自动进入 7 桶合批与 OBJ/STL 导出
    wood.addPrism(cx - 0.34f * s, cy + 0.36f * s, cz, 0.045f * s, cy + 1.18f * s, 0.038f * s, sides = 6, u = 0.22f)
    wood.addPrism(cx + 0.34f * s, cy + 0.36f * s, cz, 0.045f * s, cy + 1.18f * s, 0.038f * s, sides = 6, u = 0.22f)
    wood.addCenteredBox(cx, cy + 1.06f * s, cz, 0.42f * s, 0.06f * s, 0.05f * s, u = 0.48f)
    roof.addFrustum(cx, cy + 1.16f * s, cz, 0.48f * s, 0.14f * s, cy + 1.32f * s, 0.36f * s, 0.05f * s, u = 0.18f)
    paifangCount++
}

// 2) 在 ruleCounts 的 when(rule) 分支补上映射，并在 IsleMetrics(...) 构造时回填 paifangCount = paifangCount
// （规则计数会自动同步进右窗图鉴；若界面文案硬编码了“12 条”，一并改为 EvolutionRule.entries.size）：
EvolutionRule.COURTYARD_PAIFANG -> paifangCount

val metrics = IsleMetrics(
    // ... 原有字段
    activeRules = ruleCounts.filterValues { it > 0 }.keys,
    waterfallCount = waterfallCount,
    ruleCounts = ruleCounts,
    paifangCount = paifangCount,
)
```

### 第 3 步：在 `IsleEvolutionDiff.kt` 接入 3D 铭牌播报与五声拟音

```kotlin
// app/src/main/java/com/bykite/islecraft/islecore/IsleEvolutionDiff.kt
event(
    after.paifangCount - before.paifangCount,
    EvolutionRule.COURTYARD_PAIFANG,
    SoundCue.PAVILION_CHIME,
    "水巷牌坊",
    "匾额高悬",
    "两户粉墙夹道，青石上自然立起木构坊门。",
)
```

### 第 4 步：在 `IsleCoreTest.kt` 补一条 10 行 JVM 单测并秒级验证

```kotlin
@Test
fun `stone between opposite houses evolves into courtyard paifang`() {
    val before = IsleGrid.empty()
        .withCell(3, 0, 4, CellType.HOUSE)
        .withCell(5, 0, 4, CellType.HOUSE)
    val after = before.withCell(4, 0, 4, CellType.STONE)
    val resBefore = IsleGrammarEngine.build(before)
    val resAfter = IsleGrammarEngine.build(after)
    assertEquals(1, resAfter.metrics.paifangCount)
    assertTrue(EvolutionRule.COURTYARD_PAIFANG in resAfter.metrics.activeRules)
    assertEquals("「水巷牌坊 · 匾额高悬」", IsleEvolutionDiff.diff(resBefore.metrics, resAfter.metrics).primaryToast?.headlineZh)
}
```

执行 `./gradlew testDebugUnitTest`，约 1 秒就能确认新语法计数、3D 铭牌事件、零退化三角面与法线单位化全部成立。

---

## 构建与运行

### 环境要求
- JDK 21
- Android SDK（`compileSdk = 35`，`minSdk = 35`，`arm64-v8a`）
- PICO Spatial SDK `6.3.4`（Gradle 已配置 `maven.picoxr.com` 仓库）
- PICO Emulator `6.3.0` 或 PICO OS 6 空间设备

### 常用命令

```bash
# 运行全部 65 项纯 Kotlin 内核单元测试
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
