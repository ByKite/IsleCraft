package com.bykite.islecraft.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bykite.islecraft.IsleCraftStore
import com.bykite.islecraft.CanalTool
import com.bykite.islecraft.islecore.*
import kotlinx.coroutines.delay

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
    val cursor = state.cursor
    val totalRules = EvolutionRule.entries.size

    // Two-tap destructive safety guard on Clear Island (auto-resets after 3s)
    var confirmClear by remember { mutableStateOf(false) }
    LaunchedEffect(confirmClear) {
        if (confirmClear) {
            delay(3000L)
            confirmClear = false
        }
    }

    Column(
        modifier = modifier
            .clip(PanelShape)
            .background(GardenPalette.panelBg)
            .border(1.dp, GardenPalette.borderSubtle, PanelShape)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(9.dp),
    ) {
        // Header: Title + Undo/Redo/2-Tap Clear
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                GardenText("分层筑境蓝图", color = GardenPalette.inkPrimary, size = 19.sp, bold = true)
                GardenText(
                    "悬停预瞄 3D 光框 · 落子实时演化建筑细部",
                    color = GardenPalette.inkMuted,
                    size = 12.sp,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                GardenChip("撤销", enabled = state.canUndo, compact = true) {
                    confirmClear = false
                    IsleCraftStore.undo()
                }
                GardenChip("重做", enabled = state.canRedo, compact = true) {
                    confirmClear = false
                    IsleCraftStore.redo()
                }
                GardenChip(
                    label = if (confirmClear) "确认清空?" else "清空",
                    active = confirmClear,
                    accent = GardenPalette.vermilion,
                    accentFill = GardenPalette.vermilionDeep,
                    enabled = metrics.totalOccupied > 0,
                    compact = true,
                ) {
                    if (confirmClear) {
                        confirmClear = false
                        IsleCraftStore.clearIsland()
                    } else {
                        confirmClear = true
                    }
                }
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
                val clippedOut = state.cutawayEnabled && y > layer
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(PillShape)
                        .background(
                            when {
                                active && state.cutawayEnabled -> GardenPalette.amberDeep
                                active -> GardenPalette.jadeDeep
                                else -> GardenPalette.cardBg
                            },
                        )
                        .border(
                            1.dp,
                            when {
                                active && state.cutawayEnabled -> GardenPalette.amber
                                active -> GardenPalette.jade
                                else -> GardenPalette.borderSubtle
                            },
                            PillShape,
                        )
                        .clickable { IsleCraftStore.setLayer(y) }
                        .padding(vertical = 6.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        GardenText(
                            "L$y",
                            color = when {
                                active -> GardenPalette.inkPrimary
                                clippedOut -> Color(0xFF566B72)
                                else -> GardenPalette.inkSoft
                            },
                            size = 14.sp,
                            bold = true,
                        )
                        GardenText(
                            "$layerCount 格",
                            color = when {
                                active && state.cutawayEnabled -> GardenPalette.amber
                                active -> GardenPalette.jade
                                clippedOut -> Color(0xFF475B62)
                                else -> GardenPalette.inkMuted
                            },
                            size = 11.sp,
                        )
                    }
                }
            }
        }

        // Compact "江南四笔" Discovery Strip / Inspiration Spark Bar
        val activeHint = state.discoveryHint.takeIf { grid.canal == null }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(CardShape)
                .background(if (activeHint != null) GardenPalette.amberDeep else GardenPalette.cardBg)
                .border(
                    1.dp,
                    if (activeHint != null) GardenPalette.amber else GardenPalette.borderSubtle,
                    CardShape,
                )
                .padding(horizontal = 10.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (grid.canal != null) {
                Column(Modifier.weight(1f)) {
                    GardenText(if (state.route.isEmpty()) "渡船候航" else "航程 ${state.route.size - 1} 格",
                        color = GardenPalette.amber, size = 13.sp, bold = true)
                    GardenText(when (state.tool) {
                        CanalTool.BRIDGE -> "点平桥升高 · 点「桥+」落桥 · 用擦除拆桥"
                        CanalTool.RIVER -> "沿空地或青石开河 · 不可穿过建筑和桥头"
                        CanalTool.BUILD -> "选画笔逐格搭建 · 两处渡口保留水面"
                    }, color = GardenPalette.inkSoft, size = 12.sp)
                }
                GardenChip(if (state.soundMuted) "静音" else "五声", compact = true) { IsleCraftStore.toggleMute() }
            } else if (activeHint != null) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                    GardenText(
                        "${activeHint.badgeZh} · ${activeHint.titleZh}",
                        color = GardenPalette.amber,
                        size = 12.sp,
                        bold = true,
                    )
                    GardenText(
                        activeHint.instructionZh,
                        color = GardenPalette.inkPrimary,
                        size = 11.sp,
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    GardenChip(
                        label = if (activeHint.targetTime != null) "启灯" else "定位",
                        active = true,
                        accent = GardenPalette.amber,
                        accentFill = Color(0xFF6B4A1B),
                        compact = true,
                    ) { IsleCraftStore.focusHint(activeHint) }
                    GardenChip(
                        label = "跳过",
                        compact = true,
                    ) { IsleCraftStore.dismissDiscoveryGuide() }
                }
            } else {
                GardenText(
                    "已通江南四笔 · 轻点获取下一处高光营造建议",
                    color = GardenPalette.inkSoft,
                    size = 12.sp,
                    modifier = Modifier.weight(1f),
                )
                GardenChip(
                    label = "灵感一笔",
                    active = true,
                    accent = GardenPalette.jade,
                    accentFill = GardenPalette.jadeDeep,
                    compact = true,
                ) { IsleCraftStore.triggerInspirationSpark() }
            }
        }

        // Interactive 10x10 Blueprint Canvas with Hover-to-3D Cursor Sync
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(CardShape)
                .background(GardenPalette.wellBg)
                .border(
                    1.dp,
                    if (state.cutawayEnabled) GardenPalette.amber.copy(alpha = 0.7f) else GardenPalette.borderSubtle,
                    CardShape,
                )
                .padding(9.dp),
            contentAlignment = Alignment.Center,
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(bottom = 2.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                        GardenText(
                            LAYER_LABELS.getOrElse(layer) { "L$layer" },
                            color = if (state.cutawayEnabled) GardenPalette.amber else GardenPalette.jade,
                            size = 13.sp,
                            bold = true,
                        )
                        GardenText(
                            if (grid.canal != null) {
                                "中窗选提桥或开河 · 选画笔恢复逐格筑境"
                            } else if (state.firstBridgeGuide.active) {
                                state.firstBridgeGuide.promptZh(layer, state.selectedBrush)
                            } else if (layer > 0) {
                                "浅框=L${layer - 1}支撑位 · 金框=推荐/光框位"
                            } else {
                                "底层 L0 自动生长浮岩底锥、碎岩与垂瀑"
                            },
                            color = if (state.firstBridgeGuide.active) GardenPalette.amber else GardenPalette.inkMuted,
                            size = 11.sp,
                            bold = state.firstBridgeGuide.active,
                        )
                    }
                    GardenChip(
                        label = if (state.cutawayEnabled) "剖面开:L0-L$layer" else "分层剖面",
                        active = state.cutawayEnabled,
                        accent = GardenPalette.amber,
                        accentFill = GardenPalette.amberDeep,
                        compact = true,
                    ) { IsleCraftStore.toggleCutaway() }
                }

                for (z in 0 until IsleSpec.GRID_D) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        for (x in 0 until IsleSpec.GRID_W) {
                            val cell = grid.get(x, layer, z)
                            val point = Moor(x, z)
                            val canal = grid.canal.takeIf { layer == 0 }
                            val mark = when {
                                canal == null -> null
                                point == canal.start -> "舟"
                                point == canal.goal -> "渡"
                                point in canal.bridges -> listOf("平", "弧", "拱")[canal.bridges.getValue(point)]
                                Waterways.alongX(grid, point) != null -> "桥+"
                                else -> null
                            }
                            val below = if (layer > 0) grid.get(x, layer - 1, z) else CellType.EMPTY
                            val hasBelowSupport = layer > 0 && below != CellType.EMPTY
                            val isFocused = cursor != null && cursor.x == x && cursor.y == layer && cursor.z == z
                            val isGuideTarget = state.firstBridgeGuide.isTargetCell(layer, x, z, grid)
                            val isHintTarget = activeHint != null &&
                                activeHint.targetTime == null &&
                                activeHint.y == layer &&
                                activeHint.x == x &&
                                activeHint.z == z &&
                                cell == CellType.EMPTY

                            val fill = when {
                                cell != CellType.EMPTY -> cellFillColor(cell)
                                isGuideTarget || isHintTarget -> Color(0xFF3A2E14)
                                hasBelowSupport -> Color(0xFF1D3038)
                                else -> GardenPalette.cellEmpty
                            }
                            val stroke = when {
                                isGuideTarget || isHintTarget -> GardenPalette.amber
                                isFocused && cursor!!.isErase -> GardenPalette.vermilion
                                isFocused -> GardenPalette.jade
                                cell != CellType.EMPTY -> Color(0x55FFFFFF)
                                hasBelowSupport -> Color(0xFF436570)
                                else -> Color(0xFF20323A)
                            }
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .height(38.dp)
                                    .clip(CellShape)
                                    .background(fill)
                                    .border(if (isFocused || isGuideTarget || isHintTarget) 2.dp else 1.dp, stroke, CellShape)
                                    .semantics(mergeDescendants = true) {
                                        contentDescription = "格网_${x}_${z}"
                                    }
                                    .pointerInput(x, z) {
                                        awaitPointerEventScope {
                                            while (true) {
                                                val ev = awaitPointerEvent()
                                                when (ev.type) {
                                                    PointerEventType.Enter -> IsleCraftStore.setHoverCell(x, z)
                                                    PointerEventType.Exit -> IsleCraftStore.setHoverCell(null, null)
                                                }
                                            }
                                        }
                                    }
                                    .clickable(role = Role.Button) {
                                        confirmClear = false
                                        IsleCraftStore.tapCell(x, z)
                                    },
                                contentAlignment = Alignment.Center,
                            ) {
                                if (cell != CellType.EMPTY) {
                                    GardenText(
                                        text = mark ?: cell.shortZh,
                                        color = cellTextColor(cell),
                                        size = 13.sp,
                                        bold = true,
                                    )
                                } else if (isGuideTarget) {
                                    GardenText(
                                        text = "桥+",
                                        color = GardenPalette.amber,
                                        size = 12.sp,
                                        bold = true,
                                    )
                                } else if (isHintTarget) {
                                    GardenText(
                                        text = "荐",
                                        color = GardenPalette.amber,
                                        size = 12.sp,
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
                        .padding(vertical = 7.dp, horizontal = 4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(18.dp)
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
                .padding(horizontal = 12.dp, vertical = 7.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            GardenText(state.lastActionNote, color = GardenPalette.amber, size = 12.sp, bold = true, maxLines = 2)
            GardenText(
                "已激活规则 (${metrics.activeRules.size}/$totalRules)：" +
                    "拱桥×${metrics.archBridgeCount} · 亭阁×${metrics.evolvedPavilionCount} · " +
                    "垂瀑×${metrics.waterfallCount} · 马头墙×${metrics.horseHeadGableCount} · " +
                    "花窗×${metrics.windowCount} · 红灯×${metrics.lanternCount}",
                color = GardenPalette.inkSoft,
                size = 11.sp,
                maxLines = 2,
            )
        }
    }
}
