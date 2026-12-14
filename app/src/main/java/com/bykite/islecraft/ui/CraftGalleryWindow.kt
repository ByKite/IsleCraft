package com.bykite.islecraft.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bykite.islecraft.ExportFormat
import com.bykite.islecraft.IsleCraftStore
import com.bykite.islecraft.IsleCraftUiState
import com.bykite.islecraft.islecore.*
import com.bykite.islecraft.perf.IsleFrameMonitor
import java.util.Locale

private enum class GalleryTab(val titleZh: String) {
    ATMOSPHERE("风物氛围"),
    POETIC_CARDS("诗意营造"),
    RULES("规则图鉴"),
    EXPORT("导出蓝图"),
}

@Composable
fun CraftGalleryWindow(modifier: Modifier = Modifier) {
    val state by IsleCraftStore.uiState.collectAsState()
    var activeTab by remember { mutableStateOf(GalleryTab.ATMOSPHERE) }
    val scrollAtmosphere = rememberScrollState()
    val scrollCards = rememberScrollState()
    val scrollRules = rememberScrollState()
    val scrollExport = rememberScrollState()

    val unlockedCount = state.cardStatuses.count { it.completed }
    val activeRuleCount = state.buildResult.metrics.activeRules.size
    val totalRules = EvolutionRule.entries.size
    val totalPresets = IslePresets.galleryPresets.size

    Column(
        modifier = modifier
            .clip(PanelShape)
            .background(GardenPalette.panelBg)
            .border(1.dp, GardenPalette.borderSubtle, PanelShape)
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Header + Seal Counter
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                GardenText("风物与营造志", color = GardenPalette.inkPrimary, size = 20.sp, bold = true)
                GardenText(
                    "$totalPresets 浮岛 · $totalRules 规则($activeRuleCount/$totalRules) · 8 枚营造印章",
                    color = GardenPalette.inkMuted,
                    size = 12.sp,
                )
            }
            Box(
                modifier = Modifier
                    .clip(PillShape)
                    .background(GardenPalette.amberDeep)
                    .border(1.dp, GardenPalette.amber, PillShape)
                    .padding(horizontal = 10.dp, vertical = 5.dp),
            ) {
                GardenText("印章 $unlockedCount / 8", color = GardenPalette.amber, size = 13.sp, bold = true)
            }
        }

        // 4-Tab switcher
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            GalleryTab.entries.forEach { tab ->
                val selected = activeTab == tab
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 38.dp)
                        .clip(PillShape)
                        .background(if (selected) GardenPalette.jadeDeep else GardenPalette.cardBg)
                        .border(1.dp, if (selected) GardenPalette.jade else GardenPalette.borderSubtle, PillShape)
                        .clickable { activeTab = tab }
                        .padding(vertical = 8.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    GardenText(
                        text = tab.titleZh,
                        color = if (selected) GardenPalette.inkPrimary else GardenPalette.inkSoft,
                        size = 13.sp,
                        bold = selected,
                    )
                }
            }
        }

        // Independent per-tab ScrollState so switching tabs never jumps or drags another tab's position
        val currentScroll = when (activeTab) {
            GalleryTab.ATMOSPHERE -> scrollAtmosphere
            GalleryTab.POETIC_CARDS -> scrollCards
            GalleryTab.RULES -> scrollRules
            GalleryTab.EXPORT -> scrollExport
        }
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(currentScroll),
            verticalArrangement = Arrangement.spacedBy(11.dp),
        ) {
            when (activeTab) {
                GalleryTab.ATMOSPHERE -> AtmosphereTabContent(state)
                GalleryTab.POETIC_CARDS -> PoeticCardsTabContent(state)
                GalleryTab.RULES -> RulesEncyclopediaTabContent(state)
                GalleryTab.EXPORT -> ExportTabContent(state)
            }
        }
    }
}

@Composable
private fun AtmosphereTabContent(state: IsleCraftUiState) {
    val context = LocalContext.current

    // Non-intrusive Auto-Draft Recovery Banner (only shown if previous draft exists)
    if (state.hasAutoDraft) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(CardShape)
                .background(GardenPalette.amberDeep)
                .border(1.dp, GardenPalette.amber, CardShape)
                .padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            GardenText("检测到上次自动保存草稿", color = GardenPalette.amber, size = 13.sp, bold = true)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                GardenChip("恢复上次草稿", active = true, accent = GardenPalette.amber, accentFill = Color(0xFF6B4A1B), compact = true) {
                    IsleCraftStore.restoreAutoDraft(context)
                }
                GardenChip("清除", compact = true) {
                    IsleCraftStore.dismissAutoDraftBanner(context)
                }
            }
        }
    }

    // 0. Dual Showcase Controls: 5s Build-Up Replay + 15s Hands-Free Poetic Guided Tour
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .clip(CardShape)
                .background(if (state.timelapseActive) GardenPalette.vermilionDeep else Color(0xE61A2E2B))
                .border(1.dp, if (state.timelapseActive) GardenPalette.vermilion else GardenPalette.jade, CardShape)
                .clickable { IsleCraftStore.startOrStopTimelapse() }
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            GardenText(
                if (state.timelapseActive) "停止生长回放 (${state.timelapseStep}/${state.timelapseTotal})" else "一键筑境回放",
                color = GardenPalette.inkPrimary,
                size = 14.sp,
                bold = true,
            )
            GardenText(
                if (state.timelapseActive) state.timelapseLabelZh.orEmpty() else "5 秒逐层推演亭桥飞檐",
                color = GardenPalette.inkSoft,
                size = 11.sp,
            )
        }

        Column(
            modifier = Modifier
                .weight(1f)
                .clip(CardShape)
                .background(if (state.guidedTourActive) GardenPalette.amberDeep else GardenPalette.cardBg)
                .border(1.dp, if (state.guidedTourActive) GardenPalette.amber else GardenPalette.borderSubtle, CardShape)
                .clickable { IsleCraftStore.startOrStopGuidedTour() }
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            GardenText(
                if (state.guidedTourActive) "停止风物漫游" else "15 秒风物漫游",
                color = if (state.guidedTourActive) GardenPalette.amber else GardenPalette.inkPrimary,
                size = 14.sp,
                bold = true,
            )
            GardenText(
                "昼·暮·月夜·剖面全自动展演",
                color = GardenPalette.inkSoft,
                size = 11.sp,
            )
        }
    }

    // 1. 5 Floating Island Presets (4 showcases + 1 blank-slate starter isle)
    GardenSectionTitle("精选浮岛预设", badge = state.islandName, badgeColor = GardenPalette.jade)
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        IslePresets.galleryPresets.forEach { preset ->
            val active = state.activePresetId == preset.id
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(CardShape)
                    .background(if (active) GardenPalette.jadeDeep else GardenPalette.cardBg)
                    .border(1.dp, if (active) GardenPalette.jade else GardenPalette.borderSubtle, CardShape)
                    .semantics(mergeDescendants = true) {}
                    .clickable(role = Role.Button) { IsleCraftStore.loadPreset(preset) }
                    .padding(horizontal = 12.dp, vertical = 7.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(1.dp), modifier = Modifier.weight(1f)) {
                    GardenText(preset.titleZh, color = GardenPalette.inkPrimary, size = 14.sp, bold = true)
                    GardenText(preset.subtitleZh, color = GardenPalette.inkSoft, size = 11.sp)
                }
                Box(
                    modifier = Modifier
                        .clip(PillShape)
                        .background(GardenPalette.wellBg)
                        .border(1.dp, GardenPalette.borderSubtle, PillShape)
                        .padding(horizontal = 8.dp, vertical = 3.dp),
                ) {
                    GardenText(
                        "${preset.recommendedStyle.titleZh.take(2)}·${preset.recommendedTime.titleZh}",
                        color = GardenPalette.amber,
                        size = 11.sp,
                        bold = true,
                    )
                }
            }
        }
    }

    // 2. 3 Architectural Styles with Swatches
    GardenSectionTitle("建筑美学风格", badge = state.style.titleZh)
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        IsleStyle.entries.forEach { style ->
            val active = state.style == style
            val resolved = IsleThemeResolver.resolve(style, TimeOfDay.DAY)
            val swatches = listOf(
                resolved.buckets.getValue(MaterialBucket.WALL).stop0,
                resolved.buckets.getValue(MaterialBucket.ROOF).stop0,
                resolved.buckets.getValue(MaterialBucket.WATER).stop1,
                resolved.buckets.getValue(MaterialBucket.GLOW).stop3,
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(CardShape)
                    .background(if (active) GardenPalette.jadeDeep else GardenPalette.cardBg)
                    .border(1.dp, if (active) GardenPalette.jade else GardenPalette.borderSubtle, CardShape)
                    .clickable { IsleCraftStore.setStyle(style) }
                    .padding(horizontal = 12.dp, vertical = 7.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                    GardenText(style.titleZh, color = GardenPalette.inkPrimary, size = 14.sp, bold = true)
                    GardenText(style.subtitleZh, color = GardenPalette.inkMuted, size = 11.sp)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    swatches.forEach { rgb ->
                        Box(
                            modifier = Modifier
                                .size(15.dp)
                                .clip(CircleShape)
                                .background(Color(rgb.toArgbInt()))
                                .border(1.dp, Color(0x66FFFFFF), CircleShape),
                        )
                    }
                }
            }
        }
    }

    // 3. 3 Time-of-Day Atmospheres
    GardenSectionTitle("天光时段", badge = state.timeOfDay.titleZh, badgeColor = GardenPalette.amber)
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        TimeOfDay.entries.forEach { time ->
            val active = state.timeOfDay == time
            Box(
                modifier = Modifier
                    .weight(1f)
                    .clip(CardShape)
                    .background(if (active) GardenPalette.amberDeep else GardenPalette.cardBg)
                    .border(1.dp, if (active) GardenPalette.amber else GardenPalette.borderSubtle, CardShape)
                    .clickable { IsleCraftStore.setTimeOfDay(time) }
                    .padding(vertical = 10.dp),
                contentAlignment = Alignment.Center,
            ) {
                GardenText(
                    text = when (time) {
                        TimeOfDay.DAY -> "清朗白昼"
                        TimeOfDay.DUSK -> "琥珀暮色"
                        TimeOfDay.NIGHT -> "月夜灯火"
                    },
                    color = if (active) GardenPalette.amber else GardenPalette.inkSoft,
                    size = 14.sp,
                    bold = active,
                )
            }
        }
    }

    // 4. Clean Poetic Island Summary (no developer GPU jargon in Tab 1!)
    val m = state.buildResult.metrics
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(CardShape)
            .background(GardenPalette.wellBg)
            .border(1.dp, GardenPalette.borderSubtle, CardShape)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        GardenText("岛境物候志", color = GardenPalette.jade, size = 13.sp, bold = true)
        GardenText(
            "最高 ${m.maxStoryLevel} 层 · 拱桥 ${m.archBridgeCount} 座 · 亭阁 ${m.evolvedPavilionCount} 处 · 垂瀑 ${m.waterfallCount} 股 · 红灯 ${m.lanternCount} 盏",
            color = GardenPalette.inkPrimary,
            size = 12.sp,
        )
        GardenText(
            "地块 ${m.totalOccupied} 格（石 ${m.stoneCount} · 水 ${m.waterCount} · 屋 ${m.houseCount} · 亭 ${m.pavilionCount} · 木 ${m.treeCount}）",
            color = GardenPalette.inkMuted,
            size = 11.sp,
        )
    }
}

@Composable
private fun PoeticCardsTabContent(state: IsleCraftUiState) {
    GardenText(
        "完成任意构图即可点亮「成境」朱砂印章；轻点未完成印章，可自动定位推荐落子处。",
        color = GardenPalette.inkSoft,
        size = 13.sp,
        maxLines = 2,
    )
    state.cardStatuses.forEach { status ->
        val done = status.completed
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(CardShape)
                .background(if (done) Color(0xE61A2F2C) else GardenPalette.cardBg)
                .border(1.dp, if (done) GardenPalette.jade else GardenPalette.borderSubtle, CardShape)
                .clickable(enabled = !done) { IsleCraftStore.focusCardHint(status.card.id) }
                .padding(13.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                GardenText(status.card.titleZh, color = GardenPalette.inkPrimary, size = 16.sp, bold = true)
                Box(
                    modifier = Modifier
                        .clip(PillShape)
                        .background(if (done) GardenPalette.vermilionDeep else GardenPalette.wellBg)
                        .border(1.dp, if (done) GardenPalette.vermilion else GardenPalette.borderSubtle, PillShape)
                        .padding(horizontal = 9.dp, vertical = 3.dp),
                ) {
                    GardenText(
                        text = if (done) "成境" else "定位落子 →",
                        color = if (done) GardenPalette.vermilion else GardenPalette.jade,
                        size = 12.sp,
                        bold = true,
                    )
                }
            }
            GardenText("「${status.card.poemZh}」", color = GardenPalette.amber, size = 12.sp, maxLines = 2)
            GardenText(status.card.requirementZh, color = GardenPalette.inkSoft, size = 12.sp, maxLines = 2)

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(RoundedCornerShape(3.dp))
                    .background(GardenPalette.wellBg),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(status.progressFraction.coerceIn(0.04f, 1f))
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(3.dp))
                        .background(if (done) GardenPalette.jade else GardenPalette.amber),
                )
            }
            GardenText(status.progressTextZh, color = GardenPalette.inkMuted, size = 11.sp)
        }
    }
}

@Composable
private fun RulesEncyclopediaTabContent(state: IsleCraftUiState) {
    val metrics = state.buildResult.metrics
    val counts = metrics.ruleCounts
    val totalRules = EvolutionRule.entries.size
    GardenSectionTitle(
        title = "$totalRules 条东方建筑语法图鉴",
        badge = "已点亮 ${metrics.activeRules.size}/$totalRules",
        badgeColor = GardenPalette.jade,
    )
    GardenText(
        "所有建筑细部由纯 Kotlin 三维邻接语法实时推演，落子即触发计数并高亮新点亮规则；底层支持可插拔规则扩展注册。",
        color = GardenPalette.inkSoft,
        size = 12.sp,
        maxLines = 2,
    )
    EvolutionRule.entries.forEachIndexed { idx, rule ->
        val count = counts[rule] ?: 0
        val lit = count > 0
        val newlyLit = rule in state.newlyLitRules
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(CardShape)
                .background(
                    when {
                        newlyLit -> GardenPalette.amberDeep
                        lit -> Color(0xE6172C2A)
                        else -> GardenPalette.cardBg
                    },
                )
                .border(
                    1.dp,
                    when {
                        newlyLit -> GardenPalette.amber
                        lit -> GardenPalette.jade.copy(alpha = 0.7f)
                        else -> GardenPalette.borderSubtle
                    },
                    CardShape,
                )
                .padding(horizontal = 12.dp, vertical = 9.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp), modifier = Modifier.weight(1f)) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    GardenText(
                        String.format(Locale.US, "%02d", idx + 1),
                        color = if (lit) GardenPalette.amber else GardenPalette.inkMuted,
                        size = 12.sp,
                        bold = true,
                    )
                    GardenText(
                        rule.titleZh,
                        color = if (lit) GardenPalette.inkPrimary else GardenPalette.inkSoft,
                        size = 14.sp,
                        bold = lit,
                    )
                    if (newlyLit) {
                        GardenText("新点亮", color = GardenPalette.amber, size = 11.sp, bold = true)
                    }
                }
                GardenText(rule.descZh, color = GardenPalette.inkMuted, size = 11.sp, maxLines = 2)
            }
            Box(
                modifier = Modifier
                    .clip(PillShape)
                    .background(if (lit) GardenPalette.jadeDeep else GardenPalette.wellBg)
                    .border(1.dp, if (lit) GardenPalette.jade else GardenPalette.borderSubtle, PillShape)
                    .padding(horizontal = 9.dp, vertical = 3.dp),
            ) {
                GardenText(
                    if (lit) "×$count" else "未触发",
                    color = if (lit) GardenPalette.jade else GardenPalette.inkMuted,
                    size = 12.sp,
                    bold = lit,
                )
            }
        }
    }
    if (metrics.extensionRuleCounts.isNotEmpty()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(CardShape)
                .background(GardenPalette.wellBg)
                .border(1.dp, GardenPalette.jade, CardShape)
                .padding(11.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            GardenText("已注册可插拔扩展规则", color = GardenPalette.jade, size = 12.sp, bold = true)
            metrics.extensionRuleCounts.forEach { (id, cnt) ->
                GardenText("$id · 触发 ×$cnt", color = GardenPalette.inkSoft, size = 11.sp)
            }
        }
    }
}

@Composable
private fun ExportTabContent(state: IsleCraftUiState) {
    val context = LocalContext.current
    val telemetry by IsleCraftStore.telemetryState.collectAsState()
    var showDevTelemetry by remember { mutableStateOf(false) }

    val m = state.buildResult.metrics
    val liveCode = remember(state.grid, state.style, state.timeOfDay) {
        IsleExporter.computeBlueprintCode(
            IsleBlueprint(name = state.islandName, style = state.style, timeOfDay = state.timeOfDay, grid = state.grid),
        )
    }

    GardenSectionTitle(
        title = "实体化与蓝图体检",
        badge = if (state.exportInFlight) "导出中..." else liveCode,
        badgeColor = GardenPalette.amber,
    )
    GardenText(
        "后台异步导出全彩 28 色 .OBJ+.MTL、紧凑 Binary .STL 渲染网格（150 mm 比例）或数 KB 稀疏 .isle.json 蓝图。",
        color = GardenPalette.inkSoft,
        size = 12.sp,
        maxLines = 3,
    )

    ExportActionCard(
        title = "导出全彩 .OBJ + .MTL 模型",
        desc = "自动输出 28 色材质带与月夜自发光 .MTL，直接拖入 Blender / Unity 即显水墨粉墙黛瓦",
        accent = GardenPalette.jade,
        enabled = !state.exportInFlight,
    ) { IsleCraftStore.exportArtifact(context, ExportFormat.OBJ) }

    ExportActionCard(
        title = "导出 Binary .STL 渲染网格",
        desc = "紧凑二进制格式，按满宽 10 格 150 mm 比例导出 7 桶合并渲染网，用于 3D 预览与切片前处理",
        accent = GardenPalette.amber,
        enabled = !state.exportInFlight,
    ) { IsleCraftStore.exportArtifact(context, ExportFormat.STL) }

    ExportActionCard(
        title = "保存 .isle.json 蓝图",
        desc = "仅数 KB 稀疏体素与氛围配置，附带蓝图校验码 $liveCode",
        accent = GardenPalette.jade,
        enabled = !state.exportInFlight,
    ) { IsleCraftStore.exportArtifact(context, ExportFormat.JSON) }

    ExportActionCard(
        title = "从最近 .isle.json 蓝图恢复",
        desc = "验证本地保存的 JSON 蓝图无损回读与即刻重构",
        accent = GardenPalette.vermilion,
        enabled = !state.exportInFlight,
    ) { IsleCraftStore.importLatestJson(context) }

    // Clipboard Blueprint Share Row
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(modifier = Modifier.weight(1f)) {
            GardenChip(
                label = "复制 JSON 到剪贴板",
                compact = true,
            ) { IsleCraftStore.copyBlueprintJsonToClipboard(context) }
        }
        Box(modifier = Modifier.weight(1f)) {
            GardenChip(
                label = "从剪贴板导入蓝图",
                compact = true,
            ) { IsleCraftStore.importBlueprintFromClipboard(context) }
        }
    }

    val report = state.lastExportReport
    if (report != null || state.lastExportSummary != null) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(CardShape)
                .background(GardenPalette.wellBg)
                .border(1.dp, GardenPalette.jade, CardShape)
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                GardenText("导出体检回执", color = GardenPalette.jade, size = 13.sp, bold = true)
                if (report != null) {
                    GardenText(report.blueprintCode, color = GardenPalette.amber, size = 12.sp, bold = true)
                }
            }
            if (report != null) {
                GardenText(
                    String.format(
                        Locale.US,
                        "顶点 %d · 三角面 %d · 150mm 比例包围盒 %.1f × %.1f × %.1f mm",
                        report.vertexCount,
                        report.triangleCount,
                        report.boundsMm.widthMm,
                        report.boundsMm.depthMm,
                        report.boundsMm.heightMm,
                    ),
                    color = GardenPalette.inkPrimary,
                    size = 12.sp,
                    maxLines = 2,
                )
                val bucketLine = report.bucketStats.joinToString(" · ") { st ->
                    "${st.bucket.titleZh.take(2)}:${st.triangleCount}"
                }
                GardenText(
                    "7 材质分组面数（${report.nonEmptyBucketCount}/7 非空）：$bucketLine",
                    color = GardenPalette.inkSoft,
                    size = 11.sp,
                    maxLines = 3,
                )
            }
            if (state.lastExportSummary != null) {
                GardenText(state.lastExportSummary, color = GardenPalette.inkMuted, size = 11.sp, maxLines = 4)
            }
        }
    } else {
        GardenText(
            "当前浮岛共 ${m.totalVertices} 顶点 / ${m.totalTriangles} 三角面，点击上方任一格式即可输出体检回执。",
            color = GardenPalette.inkMuted,
            size = 11.sp,
            maxLines = 2,
        )
    }

    // Collapsible Developer Performance Telemetry Drawer (moved cleanly out of Tab 1)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(CardShape)
            .background(GardenPalette.wellBg)
            .border(1.dp, GardenPalette.borderSubtle, CardShape)
            .padding(11.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { showDevTelemetry = !showDevTelemetry },
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            GardenText("开发者性能遥测", color = GardenPalette.inkSoft, size = 13.sp, bold = true)
            GardenText(if (showDevTelemetry) "收起 ▲" else "展开 ▼", color = GardenPalette.jade, size = 12.sp, bold = true)
        }
        if (showDevTelemetry) {
            val frameSnap = IsleFrameMonitor.snapshot()
            GardenText(
                String.format(
                    Locale.US,
                    "通道 %s · 脏桶 %d/7 · 内核 %.2f ms · 上传 %.2f ms · E2E %.2f ms",
                    telemetry.lastUploaderMode,
                    telemetry.lastDirtyBuckets,
                    telemetry.lastKotlinRebuildMs,
                    telemetry.lastSdkUploadMs,
                    telemetry.lastE2eUpdateMs,
                ),
                color = GardenPalette.inkPrimary,
                size = 11.sp,
                maxLines = 2,
            )
            GardenText(
                String.format(
                    Locale.US,
                    "UI 帧间隔 (n=%d): avg %.2f ms · p95 %.2f ms · est %.1f Hz",
                    frameSnap.sampleCount,
                    frameSnap.avgMs,
                    frameSnap.p95Ms,
                    frameSnap.estimatedHz,
                ),
                color = GardenPalette.inkSoft,
                size = 11.sp,
            )
            GardenText(
                "三角面 ${state.renderBuildResult.metrics.totalTriangles} · 顶点 ${state.renderBuildResult.metrics.totalVertices}",
                color = GardenPalette.inkMuted,
                size = 11.sp,
            )
        }
    }
}

@Composable
private fun ExportActionCard(
    title: String,
    desc: String,
    accent: Color,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(CardShape)
            .background(if (enabled) GardenPalette.cardBg else Color(0xFF131D22))
            .border(1.dp, accent.copy(alpha = if (enabled) 0.65f else 0.25f), CardShape)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(13.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        GardenText(title, color = GardenPalette.inkPrimary, size = 15.sp, bold = true)
        GardenText(desc, color = GardenPalette.inkSoft, size = 12.sp, maxLines = 2)
    }
}
