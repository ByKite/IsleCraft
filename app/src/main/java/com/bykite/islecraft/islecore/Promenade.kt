package com.bykite.islecraft.islecore

import kotlin.math.abs

data class WalkerPose(val x: Float, val z: Float, val height: Float, val yaw: Float, val walking: Boolean)

object Promenade {
    private const val STEP_MS = 1300L
    private const val REST_MS = 650L
    private const val GROUND = 0.54f

    private fun clear(grid: IsleGrid, at: Moor) =
        (1 until grid.height).all { grid.get(at.x, it, at.z) == CellType.EMPTY }

    private fun stone(grid: IsleGrid, at: Moor) =
        grid.get(at.x, 0, at.z) == CellType.STONE && clear(grid, at)

    fun route(grid: IsleGrid): List<Moor> {
        val bridges = grid.canal?.bridges ?: return emptyList()
        for (at in bridges.keys.sortedBy { it.z * grid.width + it.x }) {
            val alongX = Waterways.alongX(grid, at) ?: continue
            val dx = if (alongX) 1 else 0
            val dz = if (alongX) 0 else 1
            val a = Moor(at.x - dx, at.z - dz)
            val b = Moor(at.x + dx, at.z + dz)
            if (!clear(grid, at) || !stone(grid, a) || !stone(grid, b)) continue
            return extend(grid, a, -dx, -dz).reversed() + at + extend(grid, b, dx, dz)
        }
        return emptyList()
    }

    private fun extend(grid: IsleGrid, bank: Moor, dx: Int, dz: Int): List<Moor> {
        // Prefer a straight two-cell street along the bank, then a bend or a single step.
        val directions = listOf(Moor(dz, dx), Moor(-dz, -dx), Moor(dx, dz))
        var best = listOf(bank)
        for (d in directions) {
            val first = Moor(bank.x + d.x, bank.z + d.z)
            if (!stone(grid, first)) continue
            if (best.size == 1) best = listOf(bank, first)
            for (next in directions) {
                val second = Moor(first.x + next.x, first.z + next.z)
                if (second == bank || !stone(grid, second)) continue
                if (next == d) return listOf(bank, first, second)
                if (best.size < 3) best = listOf(bank, first, second)
            }
        }
        return best
    }

    fun pose(grid: IsleGrid, path: List<Moor>, elapsedMs: Long): WalkerPose? {
        val bridges = grid.canal?.bridges ?: return null
        if (path.size !in 3..7) return null
        var bridge = -1
        for (i in path.indices) {
            val at = path[i]
            if (path.indexOf(at) != i) return null
            if (i > 0) {
                val prev = path[i - 1]
                if (abs(at.x - prev.x) + abs(at.z - prev.z) != 1) return null
            }
            // A valid span has stone only at its two openings, water beside both rails.
            if (at in bridges) {
                if (bridge >= 0 || i !in 1..3 || path.lastIndex - i !in 1..3 || !clear(grid, at)) return null
                bridge = i
            } else if (!stone(grid, at)) return null
        }
        if (bridge < 0) return null

        val duration = path.lastIndex * STEP_MS
        val leg = duration + REST_MS
        val time = elapsedMs.coerceAtLeast(0L) % (2 * leg)
        val phase = time % leg
        val step = phase.coerceAtMost(duration).toFloat() / STEP_MS
        val i = step.toInt().coerceAtMost(path.lastIndex - 1)
        val t = step - i
        val from = if (time < leg) i else path.lastIndex - i
        val direction = if (time < leg) 1 else -1
        val a = path[from]
        val b = path[from + direction]
        val distance = abs(from - bridge + direction * t)
        val height = deckHeight(distance, bridges.getValue(path[bridge]))

        val angle = pathYaw(path, from, direction, t)
        return WalkerPose(a.x + (b.x - a.x) * t, a.z + (b.z - a.z) * t, height, angle, phase < duration)
    }

    private fun deckHeight(distance: Float, level: Int): Float {
        if (distance >= 0.60f) return GROUND
        // emitArchBridge joins three parabolic samples per half-span with flat facets.
        val segment = distance / 0.20f
        val i = segment.toInt()
        val a = i / 3f
        val b = (i + 1) / 3f
        val squared = a * a + (b * b - a * a) * (segment - i)
        return GROUND + Waterways.rise(level) * (1f - squared)
    }
}
