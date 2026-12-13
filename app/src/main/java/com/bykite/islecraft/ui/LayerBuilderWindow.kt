package com.bykite.islecraft.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bykite.islecraft.IsleCraftStore
import com.bykite.islecraft.islecore.*

private val LAYER_LABELS = listOf(
    "L0 岛基水岸",
    "L1 院落廊桥",
    "L2 重楼飞阁",
    "L3 叠院悬台",
    "L4 云顶亭阁",
    "L5 凌霄宝顶",
)

@Composable
fun LayerBuilderWindow(modifier: Modifier = Modifier) {
    val state by IsleCraftStore.uiState.collectAsState()
    val layer = state.selectedLayer
    val grid = state.grid
    val metrics = state.buildResult.metrics

    Column(
        modifier = modifier
            .clip(PanelShape)
            .background(GardenPalette.panelBg)
            .border(1.dp, GardenPalette.borderSubtle, PanelShape)
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Header: Title + Undo/Redo/Clear
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                GardenText("分层筑境蓝图", color = GardenPalette.inkPrimary, size = 20.sp, bold = true)
                GardenText(
                    "点选 10×10 格网即刻生长飞檐、石桥与亭阁（再点同格拆除）",
                    color = GardenPalette.inkMuted,
                    size = 12.sp,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                GardenChip("撤销", enabled = state.canUndo) { IsleCraftStore.undo() }
                GardenChip("重做", enabled = state.canRedo) { IsleCraftStore.redo() }
                GardenChip(
                    "清空",
                    accent = GardenPalette.vermilion,
                    accentFill = GardenPalette.vermilionDeep,
                    enabled = metrics.totalOccupied > 0,
                ) { IsleCraftStore.clearIsland() }
            }
        }

        // Layer selector strip (L0..L5) with live per-layer cell count
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            for (y in 0 until IsleSpec.GRID_H) {
                var layerCount = 0
                for (z in 0 until IsleSpec.GRID_D) {
                    for (x in 0 until IsleSpec.GRID_W) {
                        if (grid.get(x, y, z) != CellType.EMPTY) layerCount++
                    }
                }
                val active = layer == y
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(PillShape)
                        .background(if (active) GardenPalette.jadeDeep else GardenPalette.cardBg)
                        .border(1.dp, if (active) GardenPalette.jade else GardenPalette.borderSubtle, PillShape)
                        .clickable { IsleCraftStore.setLayer(y) }
                        .padding(vertical = 7.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        GardenText("L$y", color = if (active) GardenPalette.inkPrimary else GardenPalette.inkSoft, size = 14.sp, bold = true)
                        GardenText("$layerCount 格", color = if (active) GardenPalette.jade else GardenPalette.inkMuted, size = 11.sp)
                    }
                }
            }
        }

        // Interactive 10x10 Blueprint Canvas
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(CardShape)
                .background(GardenPalette.wellBg)
                .border(1.dp, GardenPalette.borderSubtle, CardShape)
                .padding(10.dp),
            contentAlignment = Alignment.Center,
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                // Top subtitle inside blueprint well
                Row(
                    modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    GardenText(LAYER_LABELS.getOrElse(layer) { "L$layer" }, color = GardenPalette.jade, size = 13.sp, bold = true)
                    GardenText(
                        if (layer > 0) "浅边虚框 = 下层 L${layer - 1} 支撑位" else "底层 L0 自动长出浮岩底锥",
                        color = GardenPalette.inkMuted,
                        size = 11.sp,
                    )
                }

                for (z in 0 until IsleSpec.GRID_D) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        for (x in 0 until IsleSpec.GRID_W) {
                            val cell = grid.get(x, layer, z)
                            val below = if (layer > 0) grid.get(x, layer - 1, z) else CellType.EMPTY
                            val hasBelowSupport = layer > 0 && below != CellType.EMPTY

                            val fill = when {
                                cell != CellType.EMPTY -> cellFillColor(cell)
                                hasBelowSupport -> Color(0xFF1D3038)
                                else -> GardenPalette.cellEmpty
                            }
                            val stroke = when {
                                cell != CellType.EMPTY -> Color(0x55FFFFFF)
                                hasBelowSupport -> Color(0xFF436570)
                                else -> Color(0xFF20323A)
                            }
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .height(42.dp)
                                    .clip(CellShape)
                                    .background(fill)
                                    .border(1.dp, stroke, CellShape)
                                    .clickable { IsleCraftStore.tapCell(x, z) }
                                    .clearAndSetSemantics {
                                        contentDescription = "格网_${x}_${z}"
                                        role = Role.Button
                                    },
                                contentAlignment = Alignment.Center,
                            ) {
                                if (cell != CellType.EMPTY) {
                                    GardenText(
                                        text = cell.shortZh,
                                        color = cellTextColor(cell),
                                        size = 14.sp,
                                        bold = true,
                                    )
                                } else if (hasBelowSupport) {
                                    GardenText(
                                        text = below.shortZh,
                                        color = Color(0x559AB5BD),
                                        size = 11.sp,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // 6-Brush Palette Bar
        GardenSectionTitle("筑境画笔", badge = state.selectedBrush.titleZh, badgeColor = GardenPalette.amber)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            val orderedBrushes = listOf(
                CellType.STONE,
                CellType.WATER,
                CellType.HOUSE,
                CellType.PAVILION,
                CellType.TREE,
                CellType.EMPTY,
            )
            orderedBrushes.forEach { brush ->
                val active = state.selectedBrush == brush
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .clip(CardShape)
                        .background(if (active) GardenPalette.jadeDeep else GardenPalette.cardBg)
                        .border(1.dp, if (active) GardenPalette.jade else GardenPalette.borderSubtle, CardShape)
                        .clickable { IsleCraftStore.setBrush(brush) }
                        .padding(vertical = 8.dp, horizontal = 4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(20.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(cellFillColor(brush))
                            .border(1.dp, Color(0x66FFFFFF), RoundedCornerShape(6.dp)),
                    )
                    GardenText(
                        text = brush.titleZh,
                        color = if (active) GardenPalette.inkPrimary else GardenPalette.inkSoft,
                        size = 12.sp,
                        bold = active,
                    )
                }
            }
        }

        // Live status + active evolution rules feedback strip
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(CardShape)
                .background(GardenPalette.cardBg)
                .border(1.dp, GardenPalette.borderSubtle, CardShape)
                .padding(horizontal = 12.dp, vertical = 9.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            GardenText(state.lastActionNote, color = GardenPalette.amber, size = 13.sp, bold = true, maxLines = 2)
            GardenText(
                "已激活规则 (${metrics.activeRules.size}/12)：" +
                    "拱桥×${metrics.archBridgeCount} · 亭阁×${metrics.evolvedPavilionCount} · " +
                    "连檐×${metrics.connectedRoofCount} · 马头墙×${metrics.horseHeadGableCount} · " +
                    "花窗×${metrics.windowCount} · 红灯×${metrics.lanternCount}",
                color = GardenPalette.inkSoft,
                size = 12.sp,
                maxLines = 2,
            )
        }
    }
}
