package com.bykite.islecraft.islecore

enum class SoundCue {
    STONE_TAP, BRIDGE_CHORD, WATER_DROP, PAVILION_CHIME, ROOF_EAVE,
    WATERFALL_SPLASH, WILLOW_RUSTLE, NIGHT_WINDCHIME, CARD_UNLOCK_CHORD, ERASE_SOFT,
}

data class EvolutionToast(
    val badgeZh: String,
    val headlineZh: String,
    val detailZh: String,
    val rule: EvolutionRule?,
    val isCardUnlock: Boolean = false,
    val soundCue: SoundCue,
)

data class GrammarDiffSummary(
    val toasts: List<EvolutionToast>,
    val primaryToast: EvolutionToast?,
    val primaryCue: SoundCue,
    val newlyUnlockedCards: List<PoeticCard>,
    val newlyActivatedRules: Set<EvolutionRule>,
)

object IsleEvolutionDiff {
    fun diff(
        before: IsleMetrics,
        after: IsleMetrics,
        beforeCards: List<PoeticCardStatus> = emptyList(),
        afterCards: List<PoeticCardStatus> = emptyList(),
        placedCell: CellType? = null,
    ): GrammarDiffSummary {
        val completed = beforeCards.filter { it.completed }.mapTo(hashSetOf()) { it.card.id }
        val unlocked = afterCards.filter { it.completed && completed.add(it.card.id) }.map { it.card }
        val events = unlocked.mapTo(mutableListOf()) {
            EvolutionToast("印章解锁", "「${it.titleZh}」", it.poemZh, null, true, SoundCue.CARD_UNLOCK_CHORD)
        }
        fun event(delta: Int, rule: EvolutionRule?, cue: SoundCue, name: String, line: String, detail: String) {
            if (delta > 0) events += EvolutionToast("$name +$delta", "「$name · $line」", detail, rule, soundCue = cue)
        }
        event(after.archBridgeCount - before.archBridgeCount, EvolutionRule.WATER_ARCH_BRIDGE,
            SoundCue.BRIDGE_CHORD, "遇水成桥", "石拱已成", "一弯石拱，接起两岸人家。")
        event(after.evolvedPavilionCount - before.evolvedPavilionCount, EvolutionRule.CLIFF_PAVILION,
            SoundCue.PAVILION_CHIME, "临崖起亭", "四面来风", "登亭倚栏，远山尽入眼底。")
        event(after.waterfallCount - before.waterfallCount, null,
            SoundCue.WATERFALL_SPLASH, "悬崖垂瀑", "飞泉入云", "水出崖边，散作一帘细雨。")
        event(after.connectedRoofCount - before.connectedRoofCount, EvolutionRule.CONNECTED_EAVES_ROOF,
            SoundCue.ROOF_EAVE, "连屋生檐", "黛瓦相接", "雨沿长檐，一路滴到巷尾。")
        event(after.horseHeadGableCount - before.horseHeadGableCount, EvolutionRule.HORSE_HEAD_GABLE,
            SoundCue.ROOF_EAVE, "马头墙", "粉墙叠翠", "山墙越过屋脊，勾出几笔天光。")
        event(after.willowTreeCount - before.willowTreeCount, EvolutionRule.SCULPTED_CANOPY_TREE,
            SoundCue.WILLOW_RUSTLE, "水畔垂柳", "柳丝拂水", "风过柳梢，水面添了细纹。")
        event(after.waterStiltCount - before.waterStiltCount, EvolutionRule.WATER_PAVILION_STILTS,
            SoundCue.WATER_DROP, "水榭吊脚", "木柱凌波", "木桩托起半间临水楼。")
        val firstArchEvent = events.firstOrNull { !it.isCardUnlock }
        if (unlocked.isNotEmpty() && firstArchEvent != null && events.isNotEmpty()) {
            val topCardToast = events[0]
            val archShort = firstArchEvent.headlineZh.removePrefix("「").removeSuffix("」")
            events[0] = topCardToast.copy(
                detailZh = "同步演化：$archShort｜${topCardToast.detailZh}",
            )
        }
        val primary = events.firstOrNull()
        val cue = primary?.soundCue ?: when (placedCell) {
            CellType.WATER -> SoundCue.WATER_DROP
            CellType.EMPTY -> SoundCue.ERASE_SOFT
            CellType.PAVILION -> SoundCue.PAVILION_CHIME
            else -> SoundCue.STONE_TAP
        }
        return GrammarDiffSummary(events, primary, cue, unlocked, after.activeRules - before.activeRules)
    }
}
