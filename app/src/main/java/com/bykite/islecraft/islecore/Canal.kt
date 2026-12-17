package com.bykite.islecraft.islecore

import kotlin.math.abs
import kotlin.math.roundToInt

data class Moor(val x: Int, val z: Int)

data class Canal(val start: Moor, val goal: Moor, val bridges: Map<Moor, Int> = emptyMap())

object Waterways {
    private fun openWater(grid: IsleGrid, at: Moor) =
        grid.get(at.x, 0, at.z) == CellType.WATER && grid.get(at.x, 1, at.z) == CellType.EMPTY

    internal fun valid(grid: IsleGrid): Boolean {
        val canal = grid.canal ?: return true
        return canal.start != canal.goal && openWater(grid, canal.start) && openWater(grid, canal.goal) &&
            canal.bridges.all { (at, level) -> level in 0..2 && alongX(grid, at) != null }
    }

    fun alongX(grid: IsleGrid, at: Moor): Boolean? {
        val canal = grid.canal ?: return null
        if (at == canal.start || at == canal.goal || !openWater(grid, at)) return null
        val (x, z) = at
        fun bank(x: Int, z: Int) =
            grid.get(x, 0, z) == CellType.STONE && grid.get(x, 1, z) == CellType.EMPTY
        fun water(x: Int, z: Int) = grid.get(x, 0, z) == CellType.WATER
        return when {
            bank(x - 1, z) && bank(x + 1, z) && water(x, z - 1) && water(x, z + 1) -> true
            bank(x, z - 1) && bank(x, z + 1) && water(x - 1, z) && water(x + 1, z) -> false
            else -> null
        }
    }

    fun bridge(grid: IsleGrid, at: Moor, level: Int?): IsleGrid {
        val canal = grid.canal ?: return grid
        if (canal.bridges[at] == level) return grid
        val bridges = if (level == null) canal.bridges - at else canal.bridges + (at to level)
        return grid.withCanal(canal.copy(bridges = bridges))
    }

    fun rise(level: Int): Float {
        require(level in 0..2)
        return level * 0.12f
    }

    internal fun clearance(level: Int): Float {
        // Both hull edges fall on the first straight segment from the crown (t = 0 to 1/3).
        val segment = 2f * 0.60f / 6
        val t = segment / 0.60f
        val edgeRise = rise(level) * (1f - t * t * (0.105f / segment))
        return 0.54f - 0.12f - 0.39f + edgeRise
    }

    fun route(grid: IsleGrid): List<Moor> {
        val canal = grid.canal ?: return emptyList()
        val previous = mutableMapOf(canal.start to canal.start)
        val queue = ArrayDeque<Moor>()
        queue.addLast(canal.start)
        while (queue.isNotEmpty()) {
            val at = queue.removeFirst()
            if (at == canal.goal) {
                val path = mutableListOf(at)
                while (path.last() != canal.start) path.add(previous.getValue(path.last()))
                path.reverse()
                return path
            }
            val (x, z) = at
            // Valid bridges have stone on both sides, so water-only edges force a straight crossing.
            for (next in listOf(Moor(x + 1, z), Moor(x, z + 1), Moor(x - 1, z), Moor(x, z - 1))) {
                if (next in previous || !openWater(grid, next)) continue
                val level = canal.bridges[next]
                if (level != null && clearance(level) < 0.20f) continue
                previous[next] = at
                queue.addLast(next)
            }
        }
        return emptyList()
    }

    fun carve(grid: IsleGrid, stroke: List<Moor>): IsleGrid {
        if (stroke.isEmpty()) return grid
        if (stroke.any { !grid.inBounds(it.x, 0, it.z) }) return grid
        var result = grid
        for ((x, z) in trace(stroke)) {
            if ((1 until grid.height).any { grid.get(x, it, z) != CellType.EMPTY }) return grid
            when (result.get(x, 0, z)) {
                CellType.EMPTY, CellType.STONE -> result = result.withCell(x, 0, z, CellType.WATER)
                CellType.WATER -> Unit
                else -> return grid
            }
            if (result.canal != grid.canal) return grid
        }
        return result
    }

    internal fun trace(stroke: List<Moor>): Set<Moor> {
        var (x, z) = stroke.firstOrNull() ?: return emptySet()
        val points = linkedSetOf<Moor>()
        for (target in stroke) {
            val dx = abs(target.x - x)
            val dz = abs(target.z - z)
            val sx = target.x.compareTo(x)
            val sz = target.z.compareTo(z)
            while (true) {
                points.add(Moor(x, z))
                if (x == target.x && z == target.z) break
                // Cross the nearest cell boundary; reverse the tie order on a return stroke.
                val crossX = (2 * abs(target.x - x) - 1) * dz
                val crossZ = (2 * abs(target.z - z) - 1) * dx
                if (crossX > crossZ || (crossX == crossZ && sx > 0)) x += sx else z += sz
            }
        }
        return points
    }

    fun pick(local: Vec3, direction: Vec3?, layer: Int): Moor {
        val step = IsleSpec.CELL_SIZE
        val hit = if (direction != null && abs(direction.y) > 0.16f) {
            val t = ((layer + 0.5f)*step - local.y) / direction.y
            if (abs(t) <= 0.85f) local + direction*t else local
        } else local
        return Moor((hit.x / step + (IsleSpec.GRID_W - 1)*0.5f).roundToInt(),
            (hit.z / step + (IsleSpec.GRID_D - 1)*0.5f).roundToInt())
    }

    fun span(grid: IsleGrid, from: Moor, to: Moor): Moor? {
        val dx = abs(from.x - to.x)
        val dz = abs(from.z - to.z)
        // Permit one cell of drift along the opposite bank at oblique viewing angles.
        if (grid.get(to.x, 0, to.z) != CellType.STONE || grid.get(to.x, 1, to.z) != CellType.EMPTY) return null
        val middle = when {
            dx == 2 && dz <= 1 -> Moor((from.x + to.x) / 2, from.z)
            dz == 2 && dx <= 1 -> Moor(from.x, (from.z + to.z) / 2)
            else -> return null
        }
        return middle.takeIf { alongX(grid, it) == (dx == 2) }
    }

    const val STEP_METERS = 0.025f

    fun lift(level: Int, riseMeters: Float, previous: Int = level): Int {
        // 4 mm of hysteresis on either side of a 25 mm step.
        val position = level + riseMeters / STEP_METERS
        return if (abs(position - previous) < 0.66f) previous else position.roundToInt().coerceIn(0, 2)
    }
}

/** A gesture owns its draft. Only release on the same grid may hand it to history. */
class CanalStroke(private val grid: IsleGrid, private val from: Moor, val river: Boolean) {
    val lifting = !river && grid.canal?.bridges?.containsKey(from) == true
    private val stroke = mutableListOf(from)
    private var last: Moor? = null
    private var draft = grid
    private var level = if (lifting) grid.canal!!.bridges.getValue(from) else -1
    val blocked: Boolean get() = river && draft === grid
    internal val riverPreview get() = draft.takeIf { river && !cancelled && !blocked }
    // A newly connected route is a natural stopping point. Wait longer along an unfinished stroke.
    internal fun preparationDelayMs(): Long {
        val path = Waterways.route(draft)
        return if (path.isNotEmpty() && path != Waterways.route(grid)) 40L else 380L
    }

    private var bridge: Moor? = null
    private var landing: Moor? = null
    private var cancelled = false

    fun update(to: Moor?, riseMeters: Float): Boolean {
        if (cancelled) return false
        if (lifting) {
            val initial = grid.canal!!.bridges.getValue(from)
            handleRise = (Waterways.rise(initial) + riseMeters / Waterways.STEP_METERS * Waterways.rise(1)).coerceIn(0f, Waterways.rise(2))
            val next = Waterways.lift(initial, riseMeters, level)
            if (next == level) return false
            level = next
            bridge = from
            draft = Waterways.bridge(grid, from, level)
        } else if (to == null || !grid.inBounds(to.x, 0, to.z)) {
            cancelled = true
        } else {
            if (last == to) return false
            last = to
            if (river) {
                val retrace = stroke.indexOf(to)
                if (retrace >= 0) stroke.subList(retrace+1, stroke.size).clear() else stroke.add(to)
                val changed = Waterways.carve(grid, stroke)
                if (changed != draft) draft = changed
            } else {
                val at = Waterways.span(grid, from, to)?.takeUnless { grid.canal?.bridges?.containsKey(it) == true }
                // Across one cell, hint at the far landing. A drop still needs the opposite bank.
                val far = if (at == null && abs(from.x-to.x)+abs(from.z-to.z) == 1) {
                    val other = Moor(2*to.x-from.x, 2*to.z-from.z)
                    other.takeIf { Waterways.span(grid, from, it) == to && to !in grid.canal!!.bridges }
                } else null
                if (bridge == at && landing == far) return false
                landing = far
                bridge = at
                level = 0
                draft = if (at == null) grid else Waterways.bridge(grid, at, 0)
            }
        }
        return true
    }

    fun preview(): BucketMeshData? {
        if (cancelled) return null
        if (river) return IsleAmbientMeshes.strokePreview(Waterways.trace(stroke))
        landing?.let { return IsleAmbientMeshes.strokePreview(setOf(it)) }
        val at = bridge ?: return null
        return IsleAmbientMeshes.strokePreview(setOf(at), Waterways.alongX(grid, at), level, Waterways.route(draft))
    }

    fun handleRise(at: Moor) = handleRise.takeIf { at == from && !cancelled }
    private var handleRise: Float? = null

    fun release(current: IsleGrid, commit: Boolean): IsleGrid? {
        if (cancelled) return null
        cancelled = true
        return draft.takeIf { commit && current === grid && (river || bridge != null) }
    }
}

data class BoatPose(val x: Float, val z: Float, val yaw: Float, val arrived: Boolean)

private const val LEG_MS = 720L

/** Keep position continuous when the player calls the boat back, including halfway under a span. */
class Crossing(val path: List<Moor>, private var startMs: Long) {
    private val duration = path.lastIndex * LEG_MS
    var returning = false
        private set

    fun reverse(now: Long) {
        val travelled = (now - startMs).coerceIn(0L, duration)
        startMs = now - (duration - travelled)
        returning = !returning
    }

    fun at(now: Long): BoatPose {
        val elapsed = (now - startMs).coerceAtLeast(0L)
        if (!returning) return boatPose(path, elapsed)
        val p = boatPose(path, duration - elapsed)
        return p.copy(yaw = p.yaw + 180f, arrived = elapsed >= duration)
    }
}

internal fun pathYaw(path: List<Moor>, from: Int, direction: Int, t: Float): Float {
    fun heading(index: Int): Float {
        val p = path[index]
        val q = path[index + direction]
        return kotlin.math.atan2((q.x - p.x).toFloat(), (q.z - p.z).toFloat()) * 57.29578f
    }
    val yaw = heading(from)
    val turn = when {
        t < 0.11f && from - direction in path.indices -> heading(from - direction) - yaw
        t > 0.89f && from + 2 * direction in path.indices -> heading(from + direction) - yaw
        else -> return yaw
    }
    val blend = (0.11f - minOf(t, 1f-t)) / 0.22f
    return yaw + ((turn + 540f) % 360f - 180f) * blend
}

fun boatPose(path: List<Moor>, elapsedMs: Long): BoatPose {
    require(path.size >= 2)
    val step = (elapsedMs.coerceAtLeast(0).toFloat() / LEG_MS).coerceAtMost(path.lastIndex.toFloat())
    val i = step.toInt().coerceAtMost(path.lastIndex - 1)
    val t = step - i
    val a = path[i]
    val b = path[i + 1]
    val dx = (b.x - a.x).toFloat()
    val dz = (b.z - a.z).toFloat()
    val angle = pathYaw(path, i, 1, t)
    return BoatPose(a.x + dx * t, a.z + dz * t, angle, step >= path.lastIndex)
}
