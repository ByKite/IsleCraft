package com.bykite.islecraft.islecore

/**
 * Zero-explanation 15-second first-bridge onboarding state helper for the default
 * Misty Jiangnan preset. Guides first-time players directly to the L1 canal crossing
 * at (4, 1, 4) with the Stone brush already active, then dismisses permanently once
 * the user triggers their first live "遇水成桥" evolution or leaves the preset.
 */
data class FirstBridgeGuideState(
    val active: Boolean = true,
    val completed: Boolean = false,
    val targetX: Int = TARGET_X,
    val targetY: Int = TARGET_Y,
    val targetZ: Int = TARGET_Z,
    val wasBridgeBuilt: Boolean = false,
) {
    companion object {
        const val TARGET_PRESET_ID = "misty_jiangnan"
        const val TARGET_X = 4
        const val TARGET_Y = 1
        const val TARGET_Z = 4

        fun initial(): FirstBridgeGuideState = FirstBridgeGuideState(active = true, completed = false)
    }

    private fun hasWaterFoundation(grid: IsleGrid): Boolean =
        targetY > 0 && grid.get(targetX, targetY - 1, targetZ) == CellType.WATER

    fun isTargetCell(layer: Int, x: Int, z: Int, grid: IsleGrid): Boolean =
        active &&
            layer == targetY &&
            x == targetX &&
            z == targetZ &&
            grid.get(x, layer, z) == CellType.EMPTY &&
            hasWaterFoundation(grid)

    fun onBridgeBuilt(): FirstBridgeGuideState = copy(active = false, completed = true, wasBridgeBuilt = true)

    fun onDismissed(): FirstBridgeGuideState = copy(active = false, completed = true, wasBridgeBuilt = false)

    fun shouldRestoreFocusAfterTimelapse(activePresetId: String, grid: IsleGrid): Boolean =
        active &&
            !completed &&
            activePresetId == TARGET_PRESET_ID &&
            grid.get(targetX, targetY, targetZ) == CellType.EMPTY &&
            hasWaterFoundation(grid)

    fun promptZh(selectedLayer: Int, selectedBrush: CellType): String = when {
        selectedLayer != targetY -> "首步体验：点上方 L1 并在高亮「桥+」水道格（或直点3D金柱）落青石，即时遇水成桥"
        selectedBrush != CellType.STONE -> "首步体验：选下方「青石」画笔并点高亮「桥+」水道格（或直点3D金柱），遇水成桥"
        else -> "首步体验：直点中窗 3D 金柱或左窗「桥+」水道格落一格青石，即时遇水成桥"
    }
}
