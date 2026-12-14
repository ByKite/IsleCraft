package com.bykite.islecraft.islecore

/**
 * Non-blocking 4-step "Four Strokes of Jiangnan" (江南四笔) discovery journey
 * that teaches bridge arching, cliff waterfalls, moonlit lanterns, and 4th-story card unlocks
 * purely through spatial affordances — gracefully skipping any step whose terrain changed.
 */
enum class DiscoveryStroke(val stepNumber: Int, val titleZh: String) {
    BRIDGE(1, "第一笔 · 遇水成桥"),
    WATERFALL(2, "第二笔 · 引泉垂瀑"),
    NIGHT_LANTERNS(3, "第三笔 · 月夜启灯"),
    COURTYARD_CARD(4, "第四笔 · 叠院成境"),
    DONE(4, "初窥门径"),
}

data class DiscoveryHint(
    val stroke: DiscoveryStroke,
    val x: Int,
    val y: Int,
    val z: Int,
    val brush: CellType?,
    val titleZh: String,
    val instructionZh: String,
    val badgeZh: String,
    val targetTime: TimeOfDay? = null,
    val cardId: String? = null,
)

/**
 * Deterministic spatial building advisor powering "江南四笔" progressive hints,
 * clickable Poetic Card guidance, and the 1-tap "灵感一笔" spark button.
 */
object IsleInspirationAdvisor {

    fun nextJiangnanStroke(
        grid: IsleGrid,
        style: IsleStyle,
        timeOfDay: TimeOfDay,
        completedStrokes: Set<DiscoveryStroke>,
        activePresetId: String = FirstBridgeGuideState.TARGET_PRESET_ID,
    ): DiscoveryHint? {
        if (activePresetId != FirstBridgeGuideState.TARGET_PRESET_ID) return null

        // Stroke 1: Place STONE at L1(4,1,4) over WATER (4,0,4) -> instant arch bridge
        if (DiscoveryStroke.BRIDGE !in completedStrokes &&
            grid.get(4, 1, 4) == CellType.EMPTY &&
            grid.get(4, 0, 4) == CellType.WATER
        ) {
            return DiscoveryHint(
                stroke = DiscoveryStroke.BRIDGE,
                x = 4, y = 1, z = 4,
                brush = CellType.STONE,
                titleZh = "① 遇水成桥",
                instructionZh = "直点 3D 金柱或左窗 L1(4,4) 落一格青石，水巷即起石拱桥",
                badgeZh = "1/4",
            )
        }

        // Stroke 2: Place WATER at a cliff rim cell (prefer southern rim (4,0,8)) -> cascading cliff waterfall
        if (DiscoveryStroke.WATERFALL !in completedStrokes) {
            val preferred = findWaterfallCandidate(grid)
            if (preferred != null) {
                val (wx, wz) = preferred
                return DiscoveryHint(
                    stroke = DiscoveryStroke.WATERFALL,
                    x = wx, y = 0, z = wz,
                    brush = CellType.WATER,
                    titleZh = "② 引泉成瀑",
                    instructionZh = "切 L0 选碧水，点临崖格 ($wx,$wz) 引出凌空飞瀑",
                    badgeZh = "2/4",
                )
            }
        }

        // Stroke 3: Switch atmosphere to Moonlit Night -> warm lattice windows + rising Kongming sky lanterns
        if (DiscoveryStroke.NIGHT_LANTERNS !in completedStrokes && timeOfDay != TimeOfDay.NIGHT) {
            return DiscoveryHint(
                stroke = DiscoveryStroke.NIGHT_LANTERNS,
                x = 4, y = 1, z = 4,
                brush = null,
                titleZh = "③ 月夜放灯",
                instructionZh = "轻点「月夜」点亮万家花窗，放飞五盏孔明灯",
                badgeZh = "3/4",
                targetTime = TimeOfDay.NIGHT,
            )
        }

        // Stroke 4: Build 4th-story HOUSE atop (3,2,3) -> unlocks 8/8 tiered_courtyard Poetic Card
        if (DiscoveryStroke.COURTYARD_CARD !in completedStrokes) {
            val baseMetrics = IsleGrammarEngine.build(grid).metrics
            if (baseMetrics.maxStoryLevel < 4) {
                val roofSpot = if (grid.get(3, 3, 3) == CellType.EMPTY && grid.get(3, 2, 3) == CellType.HOUSE) {
                    Triple(3, 3, 3)
                } else {
                    findHighestHouseRoof(grid)
                }
                if (roofSpot != null) {
                    val (hx, hy, hz) = roofSpot
                    return DiscoveryHint(
                        stroke = DiscoveryStroke.COURTYARD_CARD,
                        x = hx, y = hy, z = hz,
                        brush = CellType.HOUSE,
                        titleZh = "④ 叠院凌空",
                        instructionZh = "切 L$hy 选粉墙屋落于 ($hx,$hz)，解锁「四层叠院」朱砂印章",
                        badgeZh = "4/4",
                        cardId = "tiered_courtyard",
                    )
                }
            }
        }

        return null
    }

    private fun findWaterfallCandidate(grid: IsleGrid): Pair<Int, Int>? {
        val preferred = listOf(4 to 8, 3 to 7, 2 to 6, 7 to 6, 7 to 3)
        for ((x, z) in preferred) {
            if (isValidWaterfallRim(grid, x, z)) return x to z
        }
        for (z in 0 until grid.depth) {
            for (x in 0 until grid.width) {
                if (isValidWaterfallRim(grid, x, z)) return x to z
            }
        }
        return null
    }

    private fun isValidWaterfallRim(grid: IsleGrid, x: Int, z: Int): Boolean {
        val cur = grid.get(x, 0, z)
        if (cur == CellType.WATER || cur == CellType.EMPTY) return false
        // Must touch at least one L0 empty drop-off edge to spill cleanly over the cliff
        val touchesCliff = grid.get(x - 1, 0, z) == CellType.EMPTY ||
            grid.get(x + 1, 0, z) == CellType.EMPTY ||
            grid.get(x, 0, z - 1) == CellType.EMPTY ||
            grid.get(x, 0, z + 1) == CellType.EMPTY
        if (!touchesCliff) return false
        // Prefer cells without heavy upper-floor structures directly overhead
        return grid.get(x, 1, z) == CellType.EMPTY
    }

    private fun findHighestHouseRoof(grid: IsleGrid): Triple<Int, Int, Int>? {
        for (y in (grid.height - 1) downTo 1) {
            for (z in 0 until grid.depth) {
                for (x in 0 until grid.width) {
                    if (grid.get(x, y, z) == CellType.EMPTY && grid.get(x, y - 1, z) == CellType.HOUSE) {
                        return Triple(x, y, z)
                    }
                }
            }
        }
        return null
    }

    /**
     * Computes a verified single-voxel placement hint that strictly advances the requested Poetic Card.
     * Returns null if the card is already completed or no valid single-cell move improves it.
     */
    fun suggestForCard(cardId: String, grid: IsleGrid): DiscoveryHint? {
        val baseMetrics = IsleGrammarEngine.build(grid).metrics
        val baseStatus = PoeticCards.evaluateAll(baseMetrics).firstOrNull { it.card.id == cardId } ?: return null
        if (baseStatus.completed) return null

        val candidates = collectCandidatesForCard(cardId, grid)
        for ((x, y, z, brush, title) in candidates) {
            if (grid.get(x, y, z) == brush) continue
            val nextGrid = grid.withCell(x, y, z, brush)
            val nextMetrics = IsleGrammarEngine.build(nextGrid).metrics
            val nextStatus = PoeticCards.evaluateAll(nextMetrics).firstOrNull { it.card.id == cardId } ?: continue
            if (nextStatus.completed || nextStatus.progressFraction > baseStatus.progressFraction + 1e-4f) {
                return DiscoveryHint(
                    stroke = DiscoveryStroke.DONE,
                    x = x, y = y, z = z,
                    brush = brush,
                    titleZh = title,
                    instructionZh = "在 L$y($x,$z) 落一格「${brush.titleZh}」，推进「${baseStatus.card.titleZh}」",
                    badgeZh = baseStatus.card.titleZh,
                    cardId = cardId,
                )
            }
        }
        return null
    }

    /**
     * One-tap "灵感一笔" spark advisor: picks the closest uncompleted Poetic Card and returns
     * a verified single-cell placement; once all 8 cards are complete, proposes a scenic flourish.
     */
    fun suggestNextSpark(grid: IsleGrid, cards: List<PoeticCardStatus>): DiscoveryHint? {
        val pending = cards
            .filter { !it.completed }
            .sortedByDescending { it.progressFraction }
        for (st in pending) {
            val hint = suggestForCard(st.card.id, grid)
            if (hint != null) return hint
        }
        // All 8 cards unlocked -> propose a scenic waterfall or elevated pavilion flourish
        val waterfallSpot = findWaterfallCandidate(grid)
        if (waterfallSpot != null) {
            return DiscoveryHint(
                stroke = DiscoveryStroke.DONE,
                x = waterfallSpot.first, y = 0, z = waterfallSpot.second,
                brush = CellType.WATER,
                titleZh = "飞泉添韵",
                instructionZh = "在 L0(${waterfallSpot.first},${waterfallSpot.second}) 落碧水，添一股凌空悬崖飞瀑",
                badgeZh = "灵感一笔",
            )
        }
        val highRoof = findHighestHouseRoof(grid)
        if (highRoof != null) {
            return DiscoveryHint(
                stroke = DiscoveryStroke.DONE,
                x = highRoof.first, y = highRoof.second, z = highRoof.third,
                brush = CellType.PAVILION,
                titleZh = "凌霄飞亭",
                instructionZh = "在 L${highRoof.second}(${highRoof.first},${highRoof.third}) 起一座高阁飞檐亭",
                badgeZh = "灵感一笔",
            )
        }
        return null
    }

    private data class CandidateMove(val x: Int, val y: Int, val z: Int, val brush: CellType, val titleZh: String)

    private fun collectCandidatesForCard(cardId: String, grid: IsleGrid): List<CandidateMove> {
        val out = ArrayList<CandidateMove>(24)
        when (cardId) {
            "bridge_poetry" -> {
                // First try elevated STONE over any empty spot above WATER
                for (z in 0 until grid.depth) {
                    for (x in 0 until grid.width) {
                        if (grid.get(x, 0, z) == CellType.WATER && grid.get(x, 1, z) == CellType.EMPTY) {
                            out += CandidateMove(x, 1, z, CellType.STONE, "水上架桥")
                        }
                    }
                }
                // Fallback: place WATER between two walkable cells on L0
                for (z in 1 until grid.depth - 1) {
                    for (x in 1 until grid.width - 1) {
                        if (grid.get(x, 0, z) == CellType.EMPTY) {
                            val xBank = grid.get(x - 1, 0, z) != CellType.EMPTY && grid.get(x + 1, 0, z) != CellType.EMPTY
                            val zBank = grid.get(x, 0, z - 1) != CellType.EMPTY && grid.get(x, 0, z + 1) != CellType.EMPTY
                            if (xBank || zBank) out += CandidateMove(x, 0, z, CellType.WATER, "穿巷成桥")
                        }
                    }
                }
            }

            "tiered_courtyard" -> {
                // Prioritize building upward on existing HOUSE columns (highest first)
                for (y in (grid.height - 1) downTo 1) {
                    for (z in 0 until grid.depth) {
                        for (x in 0 until grid.width) {
                            if (grid.get(x, y, z) == CellType.EMPTY && grid.get(x, y - 1, z) == CellType.HOUSE) {
                                out += CandidateMove(x, y, z, CellType.HOUSE, "加筑重楼")
                            }
                        }
                    }
                }
                out += CandidateMove(4, 0, 4, CellType.HOUSE, "筑基起屋")
            }

            "cliff_sky_pavilion" -> {
                for (y in 2 until grid.height) {
                    for (z in 1 until grid.depth - 1) {
                        for (x in 1 until grid.width - 1) {
                            if (grid.get(x, y, z) == CellType.EMPTY && grid.get(x, y - 1, z) != CellType.EMPTY) {
                                out += CandidateMove(x, y, z, CellType.PAVILION, "高台起亭")
                            }
                        }
                    }
                }
                out += CandidateMove(4, 2, 4, CellType.PAVILION, "凌空建亭")
            }

            "water_pavilion" -> {
                for (z in 0 until grid.depth) {
                    for (x in 0 until grid.width) {
                        if (grid.get(x, 0, z) == CellType.WATER && grid.get(x, 1, z) == CellType.EMPTY) {
                            out += CandidateMove(x, 1, z, CellType.PAVILION, "临水起榭")
                        }
                    }
                }
                out += CandidateMove(4, 0, 4, CellType.WATER, "凿池蓄水")
            }

            "willow_waterfront" -> {
                for (z in 0 until grid.depth) {
                    for (x in 0 until grid.width) {
                        if (grid.get(x, 0, z) == CellType.EMPTY && hasAdjacentWater(grid, x, 0, z)) {
                            out += CandidateMove(x, 0, z, CellType.TREE, "水畔植柳")
                        }
                    }
                }
                for (z in 1 until grid.depth - 1) {
                    for (x in 1 until grid.width - 1) {
                        if (grid.get(x, 0, z) == CellType.STONE && grid.get(x, 1, z) == CellType.EMPTY && hasAdjacentWater(grid, x, 0, z)) {
                            out += CandidateMove(x, 1, z, CellType.TREE, "堤上垂柳")
                        }
                    }
                }
                out += CandidateMove(4, 0, 4, CellType.WATER, "凿池引柳")
            }

            "jiangnan_eaves", "lantern_night" -> {
                for (z in 1 until grid.depth - 1) {
                    for (x in 1 until grid.width - 1) {
                        if (grid.get(x, 0, z) == CellType.EMPTY &&
                            (grid.get(x - 1, 0, z) == CellType.HOUSE || grid.get(x + 1, 0, z) == CellType.HOUSE ||
                                grid.get(x, 0, z - 1) == CellType.HOUSE || grid.get(x, 0, z + 1) == CellType.HOUSE ||
                                hasAdjacentWater(grid, x, 0, z))
                        ) {
                            out += CandidateMove(x, 0, z, CellType.HOUSE, "延展粉墙")
                        }
                    }
                }
                out += CandidateMove(4, 0, 4, CellType.HOUSE, "起屋悬灯")
            }

            else -> {
                // floating_sanctuary or any general card: expand adjacent to existing island footprint
                for (z in 1 until grid.depth - 1) {
                    for (x in 1 until grid.width - 1) {
                        if (grid.get(x, 0, z) == CellType.EMPTY) {
                            out += CandidateMove(x, 0, z, CellType.HOUSE, "丰盈浮岛")
                            if (out.size >= 8) break
                        }
                    }
                    if (out.size >= 8) break
                }
            }
        }
        return out
    }

    private fun hasAdjacentWater(grid: IsleGrid, x: Int, y: Int, z: Int): Boolean =
        grid.get(x - 1, y, z) == CellType.WATER ||
            grid.get(x + 1, y, z) == CellType.WATER ||
            grid.get(x, y, z - 1) == CellType.WATER ||
            grid.get(x, y, z + 1) == CellType.WATER
}
