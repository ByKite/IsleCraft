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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bykite.islecraft.ExportFormat
import com.bykite.islecraft.IsleCraftStore
import com.bykite.islecraft.IsleCraftUiState
import com.bykite.islecraft.islecore.*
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
    val unlockedCount = state.cardStatuses.count { it.completed }
    val activeRuleCount = state.buildResult.metrics.activeRules.size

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
                    "4 浮岛 · 12 规则($activeRuleCount/12) · 8 枚营造印章",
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

        // Scrollable Tab Body
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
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
    // 0. One-Tap Build-Up Timelapse Card (5-second architectural growth replay)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(CardShape)
            .background(if (state.timelapseActive) GardenPalette.vermilionDeep else Color(0xFF1A2E2B))
            .border(
                1.dp,
                if (state.timelapseActive) GardenPalette.vermilion else GardenPalette.jade,
                CardShape,
            )
            .clickable { IsleCraftStore.startOrStopTimelapse() }
            .padding(horizontal = 14.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp), modifier = Modifier.weight(1f)) {
            GardenText(
                if (state.timelapseActive) {
                    "筑境演进中 (${state.timelapseStep}/${state.timelapseTotal}) · ${state.timelapseLabelZh.orEmpty()}"
                } else {
                    "一键筑境生长回放（5 秒逐层演化）"
                },
                color = GardenPalette.inkPrimary,
                size = 14.sp,
                bold = true,
            )
            GardenText(
                if (state.timelapseActive) "点击停止、切层、落子或切剖面可随时中断" else "L0 浮岩水道 → 青石水巷 → 粉墙亭阁 → 叠院飞檐",
                color = GardenPalette.inkSoft,
                size = 12.sp,
            )
        }
        Box(
            modifier = Modifier
                .clip(PillShape)
                .background(if (state.timelapseActive) GardenPalette.vermilion else GardenPalette.jadeDeep)
                .border(1.dp, if (state.timelapseActive) GardenPalette.amber else GardenPalette.jade, PillShape)
                .padding(horizontal = 10.dp, vertical = 4.dp),
        ) {
            GardenText(
                if (state.timelapseActive) "停止" else "回放",
                color = GardenPalette.inkPrimary,
                size = 12.sp,
                bold = true,
            )
        }
    }

    // 1. 4 Curated Floating Island Presets
    GardenSectionTitle("精选浮岛预设", badge = state.islandName, badgeColor = GardenPalette.jade)
    Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
        IslePresets.all.forEach { preset ->
            val active = state.activePresetId == preset.id
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(CardShape)
                    .background(if (active) GardenPalette.jadeDeep else GardenPalette.cardBg)
                    .border(1.dp, if (active) GardenPalette.jade else GardenPalette.borderSubtle, CardShape)
                    .semantics(mergeDescendants = true) {
                        contentDescription = "预设_${preset.titleZh}"
                    }
                    .clickable(role = Role.Button) { IsleCraftStore.loadPreset(preset) }
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp), modifier = Modifier.weight(1f)) {
                    GardenText(preset.titleZh, color = GardenPalette.inkPrimary, size = 15.sp, bold = true)
                    GardenText(preset.subtitleZh, color = GardenPalette.inkSoft, size = 12.sp)
                }
                Box(
                    modifier = Modifier
                        .clip(PillShape)
                        .background(GardenPalette.wellBg)
                        .border(1.dp, GardenPalette.borderSubtle, PillShape)
                        .padding(horizontal = 9.dp, vertical = 4.dp),
                ) {
                    GardenText(
                        "${preset.recommendedStyle.titleZh.take(2)}·${preset.recommendedTime.titleZh}",
                        color = GardenPalette.amber,
                        size = 12.sp,
                        bold = true,
                    )
                }
            }
        }
    }

    // 2. 3 Architectural Styles with Swatches
    GardenSectionTitle("建筑美学风格", badge = state.style.titleZh)
    Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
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
                    .padding(horizontal = 14.dp, vertical = 9.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    GardenText(style.titleZh, color = GardenPalette.inkPrimary, size = 15.sp, bold = true)
                    GardenText(style.subtitleZh, color = GardenPalette.inkMuted, size = 12.sp)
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

    // 4. Real-time 7-bucket + E2E SDK Upload telemetry (explicitly separating Kotlin compute vs SDK upload)
    val m = state.renderBuildResult.metrics
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(CardShape)
            .background(GardenPalette.wellBg)
            .border(1.dp, GardenPalette.borderSubtle, CardShape)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        GardenText("7 材质桶 + 3 常驻氛围实测遥测", color = GardenPalette.jade, size = 13.sp, bold = true)
        GardenText(
            String.format(
                Locale.US,
                "内核重建 %.2f ms · SDK上传 %.2f ms · 端到端 %.2f ms",
                m.buildTimeMs, state.lastSdkUploadMs, state.lastE2eUpdateMs,
            ),
            color = GardenPalette.inkPrimary,
            size = 12.sp,
        )
        GardenText(
            "${m.totalTriangles} 面 · ${m.totalVertices} 顶点 · 最高 ${state.buildResult.metrics.maxStoryLevel} 层 · 垂瀑 ${state.buildResult.metrics.waterfallCount} 股",
            color = GardenPalette.inkSoft,
            size = 12.sp,
        )
        GardenText(
            "地块 ${state.buildResult.metrics.totalOccupied} 格（石 ${state.buildResult.metrics.stoneCount} · 水 ${state.buildResult.metrics.waterCount} · 屋 ${state.buildResult.metrics.houseCount} · 亭 ${state.buildResult.metrics.pavilionCount} · 木 ${state.buildResult.metrics.treeCount}）",
            color = GardenPalette.inkMuted,
            size = 11.sp,
        )
    }
}

@Composable
private fun PoeticCardsTabContent(state: IsleCraftUiState) {
    GardenText(
        "完成任意景观构图条件即可点亮「成境」朱砂印章，无失败惩罚。",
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
                .background(if (done) Color(0xFF1A2F2C) else GardenPalette.cardBg)
                .border(1.dp, if (done) GardenPalette.jade else GardenPalette.borderSubtle, CardShape)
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
                        text = if (done) "成境" else "营造中",
                        color = if (done) GardenPalette.vermilion else GardenPalette.inkMuted,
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
    GardenSectionTitle(
        title = "12 条东方建筑语法图鉴",
        badge = "已点亮 ${metrics.activeRules.size}/12",
        badgeColor = GardenPalette.jade,
    )
    GardenText(
        "所有建筑细部由纯 Kotlin 三维邻接语法实时推演，落子即触发计数并高亮新点亮规则。",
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
                        lit -> Color(0xFF172C2A)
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
}

@Composable
private fun ExportTabContent(state: IsleCraftUiState) {
    val context = LocalContext.current
    val m = state.buildResult.metrics
    val liveCode = remember(state.grid, state.style, state.timeOfDay) {
        IsleExporter.computeBlueprintCode(
            IsleBlueprint(name = state.islandName, style = state.style, timeOfDay = state.timeOfDay, grid = state.grid),
        )
    }

    GardenSectionTitle("实体化与蓝图体检", badge = liveCode, badgeColor = GardenPalette.amber)
    GardenText(
        "一键导出 7 材质分组 .OBJ、150 mm 比例 .STL 渲染网格或数 KB 稀疏 .isle.json，并生成精确包围盒与材质体检回执。",
        color = GardenPalette.inkSoft,
        size = 12.sp,
        maxLines = 3,
    )

    ExportActionCard(
        title = "导出 Wavefront .OBJ 模型",
        desc = "按 7 个材质桶分组（岩/水/墙/瓦/木/林/灯），适合 Blender / Unity 直接上色渲染",
        accent = GardenPalette.jade,
    ) { IsleCraftStore.exportArtifact(context, ExportFormat.OBJ) }

    ExportActionCard(
        title = "导出 ASCII .STL 渲染网格",
        desc = "按满宽 10 格约 150 mm 比例导出 7 桶合并网格，用于 3D 预览与切片前处理",
        accent = GardenPalette.amber,
    ) { IsleCraftStore.exportArtifact(context, ExportFormat.STL) }

    ExportActionCard(
        title = "保存 .isle.json 蓝图",
        desc = "仅数 KB 稀疏体素与氛围配置，附带蓝图校验码 $liveCode",
        accent = GardenPalette.jade,
    ) { IsleCraftStore.exportArtifact(context, ExportFormat.JSON) }

    ExportActionCard(
        title = "从最近 .isle.json 蓝图恢复",
        desc = "验证本地保存的 JSON 蓝图无损回读与即刻重构",
        accent = GardenPalette.vermilion,
    ) { IsleCraftStore.importLatestJson(context) }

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
}

@Composable
private fun ExportActionCard(
    title: String,
    desc: String,
    accent: Color,
    onClick: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(CardShape)
            .background(GardenPalette.cardBg)
            .border(1.dp, accent.copy(alpha = 0.65f), CardShape)
            .clickable(onClick = onClick)
            .padding(13.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        GardenText(title, color = GardenPalette.inkPrimary, size = 15.sp, bold = true)
        GardenText(desc, color = GardenPalette.inkSoft, size = 12.sp, maxLines = 2)
    }
}
