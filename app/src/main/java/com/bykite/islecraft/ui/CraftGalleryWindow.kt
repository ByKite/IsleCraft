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
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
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
    EXPORT("导出蓝图"),
}

@Composable
fun CraftGalleryWindow(modifier: Modifier = Modifier) {
    val state by IsleCraftStore.uiState.collectAsState()
    var activeTab by remember { mutableStateOf(GalleryTab.ATMOSPHERE) }
    val unlockedCount = state.cardStatuses.count { it.completed }

    Column(
        modifier = modifier
            .clip(PanelShape)
            .background(GardenPalette.panelBg)
            .border(1.dp, GardenPalette.borderSubtle, PanelShape)
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Header + Tab switcher
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                GardenText("风物与营造志", color = GardenPalette.inkPrimary, size = 20.sp, bold = true)
                GardenText(
                    "4 座预设浮岛 · 3 风貌×3 天光 · 8 枚营造印章",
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

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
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
                        .padding(vertical = 9.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    GardenText(
                        text = tab.titleZh,
                        color = if (selected) GardenPalette.inkPrimary else GardenPalette.inkSoft,
                        size = 14.sp,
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
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            when (activeTab) {
                GalleryTab.ATMOSPHERE -> AtmosphereTabContent(state)
                GalleryTab.POETIC_CARDS -> PoeticCardsTabContent(state)
                GalleryTab.EXPORT -> ExportTabContent(state)
            }
        }
    }
}

@Composable
private fun AtmosphereTabContent(state: IsleCraftUiState) {
    // 1. 4 Curated Floating Island Presets
    GardenSectionTitle("精选浮岛预设", badge = state.islandName, badgeColor = GardenPalette.jade)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        IslePresets.all.forEach { preset ->
            val active = state.activePresetId == preset.id
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(CardShape)
                    .background(if (active) GardenPalette.jadeDeep else GardenPalette.cardBg)
                    .border(1.dp, if (active) GardenPalette.jade else GardenPalette.borderSubtle, CardShape)
                    .clickable { IsleCraftStore.loadPreset(preset) }
                    .clearAndSetSemantics {
                        contentDescription = preset.titleZh
                        role = Role.Button
                    }
                    .padding(horizontal = 14.dp, vertical = 11.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp), modifier = Modifier.weight(1f)) {
                    GardenText(preset.titleZh, color = GardenPalette.inkPrimary, size = 16.sp, bold = true)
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
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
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
                    .padding(horizontal = 14.dp, vertical = 10.dp),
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
                                .size(16.dp)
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
                    .padding(vertical = 11.dp),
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

    // 4. Real-time 7-bucket batched rendering telemetry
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
        GardenText("7 材质桶常驻合批实测", color = GardenPalette.jade, size = 13.sp, bold = true)
        GardenText(
            String.format(
                Locale.US,
                "重建耗时 %.2f ms · %d 三角面 · %d 顶点 · 最高 %d 层",
                m.buildTimeMs, m.totalTriangles, m.totalVertices, m.maxStoryLevel,
            ),
            color = GardenPalette.inkPrimary,
            size = 13.sp,
        )
        GardenText(
            "地块 ${m.totalOccupied} 格（石 ${m.stoneCount} · 水 ${m.waterCount} · 屋 ${m.houseCount} · 亭 ${m.pavilionCount} · 木 ${m.treeCount}）",
            color = GardenPalette.inkMuted,
            size = 12.sp,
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

            // Progress bar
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
private fun ExportTabContent(state: IsleCraftUiState) {
    val context = LocalContext.current
    val m = state.buildResult.metrics

    GardenSectionTitle("实体化与蓝图分享", badge = "${m.totalTriangles} 面")
    GardenText(
        "当前浮岛支持一键导出标准 3D 模型与轻量蓝图，用于桌面 3D 打印、二次渲染或分享改造。",
        color = GardenPalette.inkSoft,
        size = 13.sp,
        maxLines = 3,
    )

    ExportActionCard(
        title = "导出 Wavefront .OBJ 模型",
        desc = "按 7 个材质桶分组（岩/水/墙/瓦/木/林/灯），适合 Blender / Unity 直接上色渲染",
        accent = GardenPalette.jade,
    ) { IsleCraftStore.exportArtifact(context, ExportFormat.OBJ) }

    ExportActionCard(
        title = "导出 ASCII .STL 打印件",
        desc = "自动缩放至约 150 mm 桌面手办尺寸，兼容主流切片软件",
        accent = GardenPalette.amber,
    ) { IsleCraftStore.exportArtifact(context, ExportFormat.STL) }

    ExportActionCard(
        title = "保存 .isle.json 蓝图",
        desc = "仅数 KB 稀疏体素与氛围配置，完整保留布局与昼夜风格",
        accent = GardenPalette.jade,
    ) { IsleCraftStore.exportArtifact(context, ExportFormat.JSON) }

    ExportActionCard(
        title = "从最近 .isle.json 蓝图恢复",
        desc = "验证本地保存的 JSON 蓝图无损回读与即刻重构",
        accent = GardenPalette.vermilion,
    ) { IsleCraftStore.importLatestJson(context) }

    if (state.lastExportSummary != null) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(CardShape)
                .background(GardenPalette.wellBg)
                .border(1.dp, GardenPalette.jade, CardShape)
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            GardenText("最近导出回执", color = GardenPalette.jade, size = 13.sp, bold = true)
            GardenText(state.lastExportSummary, color = GardenPalette.inkPrimary, size = 12.sp, maxLines = 4)
        }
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
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        GardenText(title, color = GardenPalette.inkPrimary, size = 15.sp, bold = true)
        GardenText(desc, color = GardenPalette.inkSoft, size = 12.sp, maxLines = 2)
    }
}
