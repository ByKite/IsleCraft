package com.bykite.islecraft.islecore

import kotlin.math.abs

/** One choice per pinch. Distances are in scene metres divided by user scale. */
internal class GripIntent(
    private val grid: IsleGrid, val start: Moor, focus: Moor?, nearAtStart: Boolean,
    private val screenRight: Vec3 = Vec3(1f, 0f, 0f),
) {
    enum class Choice { WAIT, LIFT, BANK, ORBIT }

    val handle = focus?.takeIf { (grid.canal?.bridges?.get(it) ?: 2) < 2 }
    private val onBank = grid.get(start.x, 0, start.z) == CellType.STONE
    private val gap = Waterways.alongX(grid, start) != null
    val dockLift = handle != null && canLiftFromDock(grid, start, handle)
    private var nearHandle = nearAtStart
    private var choice = Choice.WAIT
    var span: Span? = null
        private set

    fun choose(dx: Float, dy: Float, corrected: Boolean, dz: Float = 0f): Choice {
        if (choice != Choice.WAIT) return choice
        val distance = dx * dx + dy * dy + dz * dz
        if (corrected && distance <= 0.024f * 0.024f) nearHandle = true
        if (distance < 0.007f * 0.007f) return Choice.WAIT
        choice = when {
            // A real empty span should neither spin the scene nor select a different bridge.
            gap -> Choice.BANK
            handle != null && nearHandle && abs(dy) > abs(dx) * 1.2f && abs(dy) > abs(dz) -> Choice.LIFT
            dockLift && dy > 1.5f*abs(dx) && dy > abs(dz) ->
                if (dy < Waterways.STEP_METERS*0.70f) Choice.WAIT else Choice.LIFT
            onBank -> Choice.BANK
            abs(dx) > 1.4f * abs(dy) && abs(dx) > abs(dz) -> {
                span = adjacentSpan(dx)
                if (span != null) Choice.BANK else Choice.ORBIT
            }
            else -> Choice.ORBIT
        }
        return choice
    }

    // A controller ray may start one row either side of a landing, even over the water.
    // Only borrow an unbuilt, unobstructed span when the direction identifies exactly one.
    private fun adjacentSpan(dx: Float): Span? {
        val canal = grid.canal ?: return null
        if (start == canal.start || start == canal.goal || grid.get(start.x, 0, start.z) == CellType.EMPTY) return null
        val alongX = abs(screenRight.x) > abs(screenRight.z)
        val projection = if (alongX) screenRight.x else screenRight.z
        if (abs(projection) < 0.75f) return null
        val step = if (dx * projection > 0f) 1 else -1
        val x = if (alongX) step else 0
        val z = if (alongX) 0 else step
        var match: Span? = null
        // A raised facade can project onto a second row. Only borrow a span
        // straight ahead of its landing, never across the middle of a roof.
        val reach = if (grid.get(start.x, 1, start.z) != CellType.EMPTY) 2 else 1
        for (side in -reach..reach) for (forward in 0..1) {
            if (side == 0 || (abs(side) == 2 && forward == 0)) continue
            val mid = Moor(start.x + x * forward + z * side, start.z + z * forward + x * side)
            if (mid in canal.bridges || Waterways.alongX(grid, mid) != alongX) continue
            if (match != null) return null
            match = Span(Moor(mid.x - x, mid.z - z), mid, Moor(mid.x + x, mid.z + z),
                step * projection, forward == 0, if (abs(side) == 2) start else null)
        }
        return match
    }

    class Span(val from: Moor, private val mid: Moor, private val to: Moor,
               private val projection: Float, private val startedOverWater: Boolean, private val facade: Moor?) {
        fun landing(raw: Moor?, travelCells: Float): Moor? {
            if (raw == null || raw.x !in 0 until IsleSpec.GRID_W || raw.z !in 0 until IsleSpec.GRID_D) return null
            val travel = travelCells / projection
            val x = mid.x - from.x
            val z = mid.z - from.z
            val along = (raw.x - from.x) * x + (raw.z - from.z) * z
            val line = facade ?: from
            val drift = abs((raw.x - line.x) * z - (raw.z - line.z) * x)
            if (facade != null && travel < 1.5f) return from
            if (drift > 1 || travel < 0.5f || travel > 3f) return from
            if (travel >= 1.05f && (along == 2 || (startedOverWater && along == 3))) return to
            return if (along in 1..2) mid else from
        }
    }

    companion object {
        // A vertical pull on either dock can open a single obstructed straight channel.
        fun canLiftFromDock(grid: IsleGrid, dock: Moor, bridge: Moor): Boolean {
            val canal = grid.canal ?: return false
            if (dock != canal.start && dock != canal.goal) return false
            if ((canal.bridges[bridge] ?: 2) >= 2 || canal.bridges.values.count { it < 2 } != 1) return false
            val from = canal.start
            val to = canal.goal
            if (from.x != to.x && from.z != to.z) return false
            val path = Waterways.trace(listOf(from, to))
            return bridge in path && path.all {
                grid.get(it.x,0,it.z) == CellType.WATER && grid.get(it.x,1,it.z) == CellType.EMPTY
            } && Waterways.route(grid).isEmpty()
        }

        // The raised lamp and the construction plane can be a full cell apart along the view ray.
        // Test proximity in the plane perpendicular to the ray, not on the water grid.
        fun near(local: Vec3, ray: Vec3, lamp: Vec3): Boolean {
            val d = lamp - local
            val depth = d.x * ray.x + d.y * ray.y + d.z * ray.z
            if (abs(depth) > 0.85f) return false
            return (d - ray * depth).length() <= IsleSpec.CELL_SIZE * 0.64f
        }
    }
}
