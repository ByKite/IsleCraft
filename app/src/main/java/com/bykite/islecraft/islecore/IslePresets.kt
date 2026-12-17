package com.bykite.islecraft.islecore

/**
 * Four handcrafted showcase floating-island presets designed to trigger rich
 * procedural adjacency evolutions immediately on load.
 */
data class IslePreset(
    val id: String,
    val titleZh: String,
    val subtitleZh: String,
    val recommendedStyle: IsleStyle,
    val recommendedTime: TimeOfDay,
    val grid: IsleGrid,
)

object IslePresets {

    /**
     * Compact ASCII layer parser:
     * '.' = EMPTY, 'S' = STONE, 'W' = WATER, 'H' = HOUSE, 'P' = PAVILION, 'T' = TREE
     */
    private fun parseLayers(layers: Map<Int, List<String>>): IsleGrid {
        val placements = ArrayList<CellPlacement>()
        for ((y, rows) in layers) {
            rows.forEachIndexed { z, row ->
                row.forEachIndexed { x, ch ->
                    val type = when (ch) {
                        'S' -> CellType.STONE
                        'W' -> CellType.WATER
                        'H' -> CellType.HOUSE
                        'P' -> CellType.PAVILION
                        'T' -> CellType.TREE
                        else -> CellType.EMPTY
                    }
                    if (type != CellType.EMPTY) {
                        placements.add(CellPlacement(x, y, z, type))
                    }
                }
            }
        }
        return IsleGrid.fromPlacements(placements)
    }

    /**
     * Preset 1: 烟雨江南 (Default Day 1 showcase!)
     * Winding emerald canal splitting a terraced floating island, 2 automatic stone arch bridges,
     * connected whitewashed Jiangnan rooftops with horse-head gables, waterside pavilion & weeping willows.
     */
    val MISTY_JIANGNAN = IslePreset(
        id = "misty_jiangnan",
        titleZh = "烟雨江南",
        subtitleZh = "曲水双桥 · 粉墙连檐 · 垂柳水榭",
        recommendedStyle = IsleStyle.JIANGNAN,
        recommendedTime = TimeOfDay.DAY,
        grid = parseLayers(
            mapOf(
                0 to listOf(
                    "..........",
                    "..TSSS....",
                    ".SSHHWST..",
                    ".SHHHWHS..",
                    ".SSHWWHS..",
                    "..SSWWHHS.",
                    "..TSWSHHS.",
                    "...SWWWT..",
                    "....SWW...",
                    "..........",
                ),
                1 to listOf(
                    "..........",
                    "..........",
                    "...HH.....",
                    "..SHH.H...",
                    "...H..H...",
                    "....P.HH..",
                    "......HS..",
                    "......T...",
                    "..........",
                    "..........",
                ),
                2 to listOf(
                    "..........",
                    "..........",
                    "..........",
                    "...H......",
                    "..........",
                    "......H...",
                    ".......P..",
                    "..........",
                    "..........",
                    "..........",
                ),
            ),
        ),
    )

    /**
     * Preset 2: 云中悬阁 (Vertical tiered cliff sanctuary!)
     * Dramatic stepped terraces climbing to Layer 4, cliff pavilions, mountain spring & sky bridge.
     */
    val CLOUD_PAVILIONS = IslePreset(
        id = "cloud_pavilions",
        titleZh = "云中悬阁",
        subtitleZh = "四层叠院 · 孤峰飞亭 · 红灯山城",
        recommendedStyle = IsleStyle.MOUNTAIN_TOWN,
        recommendedTime = TimeOfDay.DUSK,
        grid = parseLayers(
            mapOf(
                0 to listOf(
                    "..........",
                    "...TTTT...",
                    "..SSSSSS..",
                    ".SSHWWSSS.",
                    ".SSHWSHSS.",
                    ".SSSSHSSS.",
                    "..SSSSSS..",
                    "...STTS...",
                    "..........",
                    "..........",
                ),
                1 to listOf(
                    "..........",
                    "..........",
                    "...SHHS...",
                    "..SH..HS..",
                    "..SH.SHS..",
                    "...SHHH...",
                    "....SS....",
                    "..........",
                    "..........",
                    "..........",
                ),
                2 to listOf(
                    "..........",
                    "..........",
                    "....HH....",
                    "...H..S...",
                    "...S.HH...",
                    "....HH....",
                    "..........",
                    "..........",
                    "..........",
                    "..........",
                ),
                3 to listOf(
                    "..........",
                    "..........",
                    "....H.....",
                    "......T...",
                    ".....H....",
                    ".....P....",
                    "..........",
                    "..........",
                    "..........",
                    "..........",
                ),
                4 to listOf(
                    "..........",
                    "..........",
                    "....P.....",
                    "..........",
                    "..........",
                    "..........",
                    "..........",
                    "..........",
                    "..........",
                    "..........",
                ),
            ),
        ),
    )

    /**
     * Preset 3: 双桥水巷 (Cross-canal lantern water-town!)
     * Cross-shaped jade canals surrounded by lantern-lit waterfront houses, 3 bridges & central pavilion.
     */
    val TWIN_BRIDGE_ALLEY = IslePreset(
        id = "twin_bridge_alley",
        titleZh = "双桥水巷",
        subtitleZh = "十字水街 · 三桥绕亭 · 万家灯火",
        recommendedStyle = IsleStyle.JIANGNAN,
        recommendedTime = TimeOfDay.NIGHT,
        grid = parseLayers(
            mapOf(
                0 to listOf(
                    "..........",
                    "..HHWSHT..",
                    ".SHHWSHTS.",
                    ".SSSWWSSS.",
                    ".WWWWWWWW.",
                    ".SSSWWSSS.",
                    ".THSWSHHS.",
                    "..THWSST..",
                    "..........",
                    "..........",
                ),
                1 to listOf(
                    "..........",
                    "..HH..H...",
                    "..H...H...",
                    "..........",
                    "....P.....",
                    "..........",
                    "...H..HH..",
                    "......H...",
                    "..........",
                    "..........",
                ),
                2 to listOf(
                    "..........",
                    "..H.......",
                    "..........",
                    "..........",
                    "..........",
                    "..........",
                    ".......H..",
                    "..........",
                    "..........",
                    "..........",
                ),
            ),
        ),
    )

    /**
     * Preset 4: 碧海孤灯 (Coastal harbor crescent with 5-story beacon pavilion!)
     */
    val SEA_BEACON_ISLE = IslePreset(
        id = "sea_beacon_isle",
        titleZh = "碧海孤灯",
        subtitleZh = "月牙碧湾 · 白墙叠浪 · 沧海明灯",
        recommendedStyle = IsleStyle.AZURE_ISLE,
        recommendedTime = TimeOfDay.DAY,
        grid = parseLayers(
            mapOf(
                0 to listOf(
                    "..........",
                    "...SSSS...",
                    "..SHHHSS..",
                    ".SSWWWHST.",
                    ".SWWWWHSS.",
                    ".SSWWWHSS.",
                    "..SWSHHS..",
                    "...STTS...",
                    "..........",
                    "..........",
                ),
                1 to listOf(
                    "..........",
                    "..........",
                    "...HHH....",
                    "......HS..",
                    "......HH..",
                    "...S..H...",
                    ".....HH...",
                    "..........",
                    "..........",
                    "..........",
                ),
                2 to listOf(
                    "..........",
                    "..........",
                    "....H.....",
                    "......H...",
                    "......H...",
                    "..........",
                    "..........",
                    "..........",
                    "..........",
                    "..........",
                ),
                3 to listOf(
                    "..........",
                    "..........",
                    "..........",
                    "......H...",
                    "..........",
                    "..........",
                    "..........",
                    "..........",
                    "..........",
                    "..........",
                ),
                4 to listOf(
                    "..........",
                    "..........",
                    "..........",
                    "......P...",
                    "..........",
                    "..........",
                    "..........",
                    "..........",
                    "..........",
                    "..........",
                ),
            ),
        ),
    )

    /**
     * Preset 5 (Starter Sandbox): 素岩初境 (Minimalist 0/8 poetic card starter rock terrace)
     * Gives creators a clean floating cliff with a small spring pond & lone willow to craft from scratch.
     */
    val STARTER_ISLE = IslePreset(
        id = "starter_isle",
        titleZh = "素岩初境",
        subtitleZh = "净岩素池 · 零印章白板 · 自由起境",
        recommendedStyle = IsleStyle.JIANGNAN,
        recommendedTime = TimeOfDay.DAY,
        grid = parseLayers(
            mapOf(
                0 to listOf(
                    "..........",
                    "..........",
                    "..........",
                    "...SST....",
                    "...SWWS...",
                    "...SSSS...",
                    "..........",
                    "..........",
                    "..........",
                    "..........",
                ),
            ),
        ),
    )

    val LANTERN_REACH = IslePreset(
        id = "lantern_reach",
        titleZh = "晚渡",
        subtitleZh = "提桥放舟 · 一笔开河",
        recommendedStyle = IsleStyle.JIANGNAN,
        recommendedTime = TimeOfDay.DUSK,
        grid = parseLayers(mapOf(
            0 to listOf(
                "..........",
                "..THSHHT..",
                ".THHWHHHT.",
                ".TSSWSST..",
                ".HHTWSSS..",
                ".HSSWSSHT.",
                ".TSWWWSH..",
                "..SWWWTT..",
                "...SWWS...",
                "..........",
            ),
            1 to listOf(
                "..........",
                "...HHH....",
                "..H...HH..",
                "..........",
                ".HH.......",
                "..........",
                ".......P..",
            ),
            2 to listOf("..........", "....P....."),
        )).withCanal(Canal(Moor(4, 7), Moor(4, 2), mapOf(Moor(4, 5) to 0))),
    )

    val all: List<IslePreset> = listOf(
        MISTY_JIANGNAN,
        CLOUD_PAVILIONS,
        TWIN_BRIDGE_ALLEY,
        SEA_BEACON_ISLE,
    )

    val galleryPresets: List<IslePreset> = listOf(LANTERN_REACH) + all + STARTER_ISLE

    fun byId(id: String): IslePreset = galleryPresets.firstOrNull { it.id == id } ?: MISTY_JIANGNAN
}
