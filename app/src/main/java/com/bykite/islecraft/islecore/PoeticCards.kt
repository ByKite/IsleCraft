package com.bykite.islecraft.islecore

/**
 * Eight poetic building composition cards ("诗意营造卡") providing gentle, failure-free creative goals.
 */
data class PoeticCard(
    val id: String,
    val titleZh: String,
    val poemZh: String,
    val requirementZh: String,
    val evaluate: (IsleMetrics) -> PoeticCardStatus,
)

data class PoeticCardStatus(
    val card: PoeticCard,
    val completed: Boolean,
    val progressFraction: Float,
    val progressTextZh: String,
)

object PoeticCards {

    private fun frac(current: Int, target: Int): Float =
        (current.toFloat() / target.coerceAtLeast(1)).coerceIn(0f, 1f)

    val all: List<PoeticCard> = listOf(
        PoeticCard(
            id = "arch_over_water",
            titleZh = "小桥流水",
            poemZh = "一泓碧水穿檐过，石拱轻卧映清波",
            requirementZh = "跨水石拱桥 ≥ 1 座，且碧水道 ≥ 6 格",
            evaluate = { m ->
                val done = m.archBridgeCount >= 1 && m.waterCount >= 6
                val p = (frac(m.archBridgeCount, 1) + frac(m.waterCount, 6)) * 0.5f
                PoeticCardStatus(
                    card = byId("arch_over_water"),
                    completed = done,
                    progressFraction = p,
                    progressTextZh = "拱桥 ${m.archBridgeCount}/1 · 水道 ${m.waterCount}/6",
                )
            },
        ),
        PoeticCard(
            id = "triple_bridge_pavilion",
            titleZh = "双桥映亭",
            poemZh = "曲水双桥连旧巷，一亭翼然枕烟霞",
            requirementZh = "石拱桥 ≥ 2 座，且亭阁 ≥ 1 座",
            evaluate = { m ->
                val done = m.archBridgeCount >= 2 && m.evolvedPavilionCount >= 1
                val p = (frac(m.archBridgeCount, 2) + frac(m.evolvedPavilionCount, 1)) * 0.5f
                PoeticCardStatus(
                    card = byId("triple_bridge_pavilion"),
                    completed = done,
                    progressFraction = p,
                    progressTextZh = "拱桥 ${m.archBridgeCount}/2 · 亭阁 ${m.evolvedPavilionCount}/1",
                )
            },
        ),
        PoeticCard(
            id = "cliff_sky_pavilion",
            titleZh = "孤峰悬阁",
            poemZh = "临崖三叠起飞檐，云雾生处闻铃声",
            requirementZh = "在 L2（第 3 层）及以上建成亭阁 ≥ 1 座",
            evaluate = { m ->
                val done = m.highPavilionCount >= 1
                PoeticCardStatus(
                    card = byId("cliff_sky_pavilion"),
                    completed = done,
                    progressFraction = frac(m.highPavilionCount, 1),
                    progressTextZh = "高台悬亭 ${m.highPavilionCount}/1（最高 ${m.maxStoryLevel} 层）",
                )
            },
        ),
        PoeticCard(
            id = "lantern_water_alley",
            titleZh = "灯火水巷",
            poemZh = "万家灯火落寒溪，红笼摇曳晚风低",
            requirementZh = "临水粉墙屋 ≥ 5 格，且亮灯灯笼 ≥ 10 盏",
            evaluate = { m ->
                val done = m.waterfrontHouseCount >= 5 && m.lanternCount >= 10
                val p = (frac(m.waterfrontHouseCount, 5) + frac(m.lanternCount, 10)) * 0.5f
                PoeticCardStatus(
                    card = byId("lantern_water_alley"),
                    completed = done,
                    progressFraction = p,
                    progressTextZh = "临水屋 ${m.waterfrontHouseCount}/5 · 红灯 ${m.lanternCount}/10",
                )
            },
        ),
        PoeticCard(
            id = "connected_eaves",
            titleZh = "粉墙连檐",
            poemZh = "黛瓦参差连脊起，马头错落入云屏",
            requirementZh = "连屋飞檐 ≥ 6 格，且马头山墙 ≥ 2 处",
            evaluate = { m ->
                val done = m.connectedRoofCount >= 6 && m.horseHeadGableCount >= 2
                val p = (frac(m.connectedRoofCount, 6) + frac(m.horseHeadGableCount, 2)) * 0.5f
                PoeticCardStatus(
                    card = byId("connected_eaves"),
                    completed = done,
                    progressFraction = p,
                    progressTextZh = "连檐 ${m.connectedRoofCount}/6 · 马头墙 ${m.horseHeadGableCount}/2",
                )
            },
        ),
        PoeticCard(
            id = "willow_waterfront",
            titleZh = "翠柳映波",
            poemZh = "碧丝低拂石堤岸，几树春风照镜湖",
            requirementZh = "临水垂柳 ≥ 2 株，且总翠木 ≥ 3 株",
            evaluate = { m ->
                val done = m.willowTreeCount >= 2 && m.treeCount >= 3
                val p = (frac(m.willowTreeCount, 2) + frac(m.treeCount, 3)) * 0.5f
                PoeticCardStatus(
                    card = byId("willow_waterfront"),
                    completed = done,
                    progressFraction = p,
                    progressTextZh = "垂柳 ${m.willowTreeCount}/2 · 翠木 ${m.treeCount}/3",
                )
            },
        ),
        PoeticCard(
            id = "tiered_courtyard",
            titleZh = "叠院凌空",
            poemZh = "层楼叠阁倚清霄，步步石阶入画桥",
            requirementZh = "叠建至 4 层及以上，且粉墙屋 ≥ 12 格",
            evaluate = { m ->
                val done = m.maxStoryLevel >= 4 && m.houseCount >= 12
                val p = (frac(m.maxStoryLevel, 4) + frac(m.houseCount, 12)) * 0.5f
                PoeticCardStatus(
                    card = byId("tiered_courtyard"),
                    completed = done,
                    progressFraction = p,
                    progressTextZh = "高度 ${m.maxStoryLevel}/4 层 · 粉墙屋 ${m.houseCount}/12",
                )
            },
        ),
        PoeticCard(
            id = "harmony_sanctuary",
            titleZh = "浮岛大境",
            poemZh = "悬崖碧水筑桃源，屋舍桥亭树影全",
            requirementZh = "石/水/屋/桥/亭/木六要素齐全，总地块 ≥ 36 格",
            evaluate = { m ->
                var pillars = 0
                if (m.stoneCount > 0) pillars++
                if (m.waterCount > 0) pillars++
                if (m.houseCount > 0) pillars++
                if (m.archBridgeCount > 0) pillars++
                if (m.evolvedPavilionCount > 0) pillars++
                if (m.treeCount > 0) pillars++
                val done = pillars == 6 && m.totalOccupied >= 36
                val p = (frac(pillars, 6) + frac(m.totalOccupied, 36)) * 0.5f
                PoeticCardStatus(
                    card = byId("harmony_sanctuary"),
                    completed = done,
                    progressFraction = p,
                    progressTextZh = "六境 $pillars/6 · 总地块 ${m.totalOccupied}/36",
                )
            },
        ),
    )

    fun byId(id: String): PoeticCard = all.first { it.id == id }

    fun evaluateAll(metrics: IsleMetrics): List<PoeticCardStatus> =
        all.map { it.evaluate(metrics) }
}
