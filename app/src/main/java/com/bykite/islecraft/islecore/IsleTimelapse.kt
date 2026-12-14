package com.bykite.islecraft.islecore

data class TimelapseFrame(
    val stepIndex: Int,
    val totalSteps: Int,
    val maxLayer: Int,
    val stageTitleZh: String,
    val stageSubtitleZh: String,
    val grid: IsleGrid,
)

object IsleTimelapse {
    private val stages = listOf(
        "浮岩水道" to "浮岩托起第一道水光",
        "青石水巷" to "人家沿着水巷落脚",
        "廊桥重屋" to "廊桥接起两岸屋舍",
        "粉墙亭阁" to "粉墙之上，亭阁初现",
        "叠院飞檐" to "庭院层叠，檐角向天",
        "云顶亭阁" to "云过高阁，俯望水巷",
        "凌霄宝顶" to "一笔收顶，满岛入画",
    )

    fun buildFrames(grid: IsleGrid): List<TimelapseFrame> {
        val cells = grid.nonEmptyCells()
        if (cells.isEmpty()) return emptyList()
        val base = cells.filter { it.y == 0 && (it.type == CellType.WATER || it.type == CellType.STONE) }
        val steps = mutableListOf<Int>()
        if (base.isNotEmpty()) steps += 0
        for (layer in 0 until grid.height) {
            if (cells.count { it.y == layer } > (if (layer == 0) base.size else 0)) steps += layer + 1
        }
        return steps.mapIndexed { index, step ->
            val layer = (step - 1).coerceAtLeast(0)
            val (title, subtitle) = stages[step]
            val snapshot = when {
                index == steps.lastIndex -> grid
                step == 0 -> IsleGrid.fromPlacements(base)
                else -> grid.upToLayer(layer)
            }
            TimelapseFrame(index, steps.size, layer, title, subtitle, snapshot)
        }
    }
}
