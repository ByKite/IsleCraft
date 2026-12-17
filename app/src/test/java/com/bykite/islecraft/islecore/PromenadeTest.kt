package com.bykite.islecraft.islecore

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PromenadeTest {
    private val center = Moor(4, 4)

    private fun crossing(alongX: Boolean = true): IsleGrid {
        val start = if (alongX) Moor(4, 3) else Moor(3, 4)
        val goal = if (alongX) Moor(4, 5) else Moor(5, 4)
        var grid = IsleGrid.empty().withCell(4, 0, 4, CellType.WATER)
        for (d in listOf(-1, 1)) {
            grid = grid.withCell(4 + d, 0, 4, if (alongX) CellType.STONE else CellType.WATER)
                .withCell(4, 0, 4 + d, if (alongX) CellType.WATER else CellType.STONE)
        }
        return grid.withCanal(Canal(start, goal, mapOf(center to 2)))
    }

    @Test fun requiresAnActualManualBridge() {
        val grid = crossing()
        val path = Promenade.route(grid)
        for (removed in listOf(grid.withCanal(null), Waterways.bridge(grid, center, null))) {
            assertTrue(Promenade.route(removed).isEmpty())
            assertNull(Promenade.pose(removed, path, 1300L))
        }
        assertNull(Promenade.pose(grid, emptyList(), 0L))
    }

    @Test fun followsAllSixDeckFacetsOnBothAxesAtEveryLevel() {
        for (alongX in listOf(true, false)) {
            val grid = crossing(alongX)
            val path = Promenade.route(grid)
            val banks = if (alongX) listOf(Moor(3, 4), center, Moor(5, 4))
                        else listOf(Moor(4, 3), center, Moor(4, 5))
            assertEquals(banks, path)
            for (level in 0..2) {
                val lifted = Waterways.bridge(grid, center, level)
                fun at(ms: Long) = requireNotNull(Promenade.pose(lifted, path, ms))
                val rise = Waterways.rise(level)
                assertEquals(0.54f + rise, at(1300L).height, 1e-6f)
                for (sign in listOf(-1, 1)) {
                    assertEquals(0.54f, at(1300L + sign * 780).height, 1e-6f)
                    for ((i, numerator) in listOf(17, 13, 5).withIndex()) {
                        val p = at(1300L + sign * (130 + i * 260))
                        val along = 4f + sign * (0.1f + i * 0.2f)
                        assertEquals(if (alongX) along else 4f, p.x, 1e-6f)
                        assertEquals(if (alongX) 4f else along, p.z, 1e-6f)
                        assertEquals(0.54f + rise * numerator / 18f, p.height, 1e-6f)
                        assertEquals(boatPose(path, 720L).yaw, p.yaw, 1e-4f)
                    }
                }
            }
        }
    }

    @Test fun stopsOnEachBankAndReturnsFacingBackwards() {
        val grid = crossing()
        val path = Promenade.route(grid)
        fun at(ms: Long) = requireNotNull(Promenade.pose(grid, path, ms))
        assertEquals(5f, at(2600L).x, 1e-6f)
        assertEquals(0.54f, at(2600L).height, 1e-6f)
        assertFalse(at(2600L).walking)
        assertEquals(at(2600L), at(3000L))
        val back = at(4550L)
        assertTrue(back.walking)
        assertEquals(4f, back.x, 1e-6f)
        assertEquals(at(1300L).height, back.height, 1e-6f)
        assertEquals(-90f, back.yaw, 1e-4f)
        assertFalse(at(6000L).walking)
        assertEquals(3f, at(6000L).x, 1e-6f)
        assertEquals(at(0L), at(6500L))
    }

    @Test fun extendsAlongOpenStreetsAndRejectsEditsAnywhereOnThePath() {
        val grid = IslePresets.LANTERN_REACH.grid
        val path = Promenade.route(grid)
        assertEquals(listOf(Moor(2, 6), Moor(2, 5), Moor(3, 5), Moor(4, 5),
            Moor(5, 5), Moor(5, 4), Moor(5, 3)), path)
        for (i in listOf(1, 4)) {
            val turn = requireNotNull(Promenade.pose(grid, path, i * 1300L))
            assertEquals(boatPose(path, i * 720L).yaw, turn.yaw, 1e-4f)
            assertEquals(0.54f, turn.height, 1e-6f)
        }
        for (type in listOf(CellType.HOUSE, CellType.TREE, CellType.WATER, CellType.EMPTY)) {
            val edited = grid.withCell(5, 0, 3, type)
            assertNull(Promenade.pose(edited, path, 0L))
            assertFalse(Moor(5, 3) in Promenade.route(edited))
        }
        for (x in 3..5) {
            val covered = grid.withCell(x, 3, 5, CellType.PAVILION)
            assertTrue(Promenade.route(covered).isEmpty())
            assertNull(Promenade.pose(covered, path, 0L))
        }
    }

    @Test fun choosesOneBridgeRegardlessOfInsertionOrderAndSkipsBlockedSpans() {
        val second = Moor(4, 6)
        val grid = crossing().withCell(4, 0, 6, CellType.WATER).withCell(4, 0, 7, CellType.WATER)
            .withCell(3, 0, 6, CellType.STONE).withCell(5, 0, 6, CellType.STONE)
            .withCell(3, 0, 5, CellType.STONE)
        val both = Waterways.bridge(grid, second, 1)
        val reversed = Waterways.bridge(Waterways.bridge(both, center, null), center, 2)
        val path = Promenade.route(both)
        assertEquals(path, Promenade.route(reversed))
        assertTrue(center in path && second !in path)
        assertTrue(second in Promenade.route(both.withCell(4, 2, 4, CellType.TREE)))
        assertNull(Promenade.pose(both, listOf(center, Moor(3, 4), Moor(3, 5)), 0L))
        assertNull(Promenade.pose(both, listOf(Moor(3, 4), center, Moor(3, 4)), 0L))
        assertNull(Promenade.pose(both, listOf(Moor(3, 5), center, Moor(5, 4)), 0L))
        assertNull(Promenade.pose(both, listOf(Moor(5, 4), center, Moor(3, 4),
            Moor(3, 5), Moor(3, 6), second, Moor(5, 6)), 0L))
    }
}
