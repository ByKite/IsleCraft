package com.bykite.islecraft.islecore

import org.junit.Assert.*
import org.junit.Test

class CanalTest {
    private val start = Moor(3, 1)
    private val goal = Moor(3, 5)
    private val center = Moor(3, 3)
    private val straight = (1..5).map { Moor(3, it) }
    private val river = IsleGrid.fromPlacements(
        straight.map { CellPlacement(it.x, 0, it.z, CellType.WATER) } +
            listOf(CellPlacement(2, 0, 3, CellType.STONE), CellPlacement(4, 0, 3, CellType.STONE)),
    ).withCanal(Canal(start, goal))

    private fun blueprint(grid: IsleGrid) = IsleBlueprint(
        name = "水巷", style = IsleStyle.JIANGNAN, timeOfDay = TimeOfDay.DAY, grid = grid,
    )

    @Test fun onlyHighArchClearsBothEdgesOfBoat() {
        assertEquals(true, Waterways.alongX(river, center))
        assertEquals(straight, Waterways.route(river))
        var grid = river
        for (level in 0..2) {
            grid = Waterways.bridge(grid, center, level)
            assertEquals(mapOf(center to level), grid.canal?.bridges)
            assertEquals(listOf(0f, 0.12f, 0.24f)[level], Waterways.rise(level), 0.00001f)
            assertEquals(listOf(0.030f, 0.143f, 0.256f)[level], Waterways.clearance(level), 0.00001f)
            assertEquals(if (level == 2) straight else emptyList(), Waterways.route(grid))
        }
        for (level in listOf(-1, 3)) assertSame(grid, Waterways.bridge(grid, center, level))
        assertEquals(river, Waterways.bridge(grid, center, null))
    }

    @Test fun rotatedBridgeAndTurnAfterExit() {
        val path = listOf(Moor(2, 3), center, Moor(4, 3), Moor(4, 4))
        val grid = IsleGrid.fromPlacements(
            path.map { CellPlacement(it.x, 0, it.z, CellType.WATER) } +
                listOf(CellPlacement(3, 0, 2, CellType.STONE), CellPlacement(3, 0, 4, CellType.STONE)),
        ).withCanal(Canal(path.first(), path.last()))
        assertEquals(false, Waterways.alongX(grid, center))
        assertEquals(path, Waterways.route(Waterways.bridge(grid, center, 2)))
        assertTrue(Waterways.route(Waterways.bridge(grid, center, 1)).isEmpty())
        assertNull(Waterways.alongX(grid, Moor(4, 3)))
    }

    @Test fun lowBridgeReroutesAndHighBridgeRestoresShortestPath() {
        val low = Waterways.bridge(river, center, 0)
        val bypass = Waterways.carve(low, listOf(Moor(3, 2), Moor(1, 2), Moor(1, 4), Moor(3, 4)))
        val detour = listOf(start, Moor(3, 2), Moor(2, 2), Moor(1, 2), Moor(1, 3),
            Moor(1, 4), Moor(2, 4), Moor(3, 4), goal)
        assertEquals(detour, Waterways.route(bypass))
        assertEquals(straight, Waterways.route(Waterways.bridge(bypass, center, 2)))
        assertTrue(Waterways.route(bypass.withCell(1, 1, 3, CellType.HOUSE)).isEmpty())
        val both = Waterways.carve(bypass, listOf(Moor(3, 2), Moor(5, 2), Moor(5, 4), Moor(3, 4)))
        val choice = Waterways.route(both)
        assertEquals(detour.size, choice.size)
        val json = IsleExporter.exportJson(blueprint(both))
        assertEquals(choice, Waterways.route(IsleExporter.importJson(json).getOrThrow().grid))
    }

    @Test fun docksAreDistinctOpenWaterAndProtected() {
        val plain = river.withCanal(null)
        assertNull(plain.canal)
        assertTrue(Waterways.route(plain).isEmpty())
        for (invalid in listOf(start, Moor(2, 3), Moor(-1, 1), Moor(9, 9))) {
            assertSame(plain, plain.withCanal(Canal(start, invalid)))
        }
        assertNull(plain.withCell(3, 1, 1, CellType.TREE).withCanal(Canal(start, goal)).canal)
        for (dock in listOf(start, goal)) {
            assertSame(river, river.withCell(dock.x, 0, dock.z, CellType.EMPTY))
            assertSame(river, river.withCell(dock.x, 1, dock.z, CellType.PAVILION))
        }
        val dockAtBridge = river.withCanal(Canal(center, goal))
        assertNull(Waterways.alongX(dockAtBridge, center))
        assertSame(dockAtBridge, Waterways.bridge(dockAtBridge, center, 2))
    }

    @Test fun ordinaryEditsRemoveOnlyInvalidBridges() {
        val high = Waterways.bridge(river, center, 2)
        for (change in listOf(
            CellPlacement(3, 0, 3, CellType.STONE), CellPlacement(3, 1, 3, CellType.STONE),
            CellPlacement(2, 0, 3, CellType.HOUSE), CellPlacement(4, 1, 3, CellType.TREE),
            CellPlacement(3, 0, 2, CellType.EMPTY), CellPlacement(3, 0, 4, CellType.STONE),
        )) {
            val changed = high.withCell(change.x, change.y, change.z, change.type)
            assertEquals(Canal(start, goal), changed.canal)
            assertNull(Waterways.alongX(changed, center))
            assertSame(changed, Waterways.bridge(changed, center, 1))
        }
        val blocked = high.withCell(3, 1, 2, CellType.HOUSE)
        assertEquals(high.canal, blocked.canal)
        assertTrue(Waterways.route(blocked).isEmpty())
        assertEquals(high, blocked.upToLayer(0))
    }

    @Test fun oneStrokeInterpolatesOrthogonallyThroughBareStone() {
        val grid = IsleGrid.empty().withCell(1, 0, 2, CellType.STONE)
        val stroke = listOf(Moor(1, 2), Moor(1, 2), Moor(5, 5))
        val carved = Waterways.carve(grid, stroke)
        assertEquals(8, carved.countOf(CellType.WATER))
        val route = Waterways.route(carved.withCanal(Canal(stroke.first(), stroke.last())))
        assertEquals(8, route.size)
        assertEquals(CellType.STONE, grid.get(1, 0, 2))
    }

    @Test fun failedStrokeRollsBackEveryCell() {
        val high = Waterways.bridge(river, center, 2)
        val stroke = listOf(Moor(0, 3), center)
        assertSame(high, Waterways.carve(high, stroke))
        assertSame(high, Waterways.carve(high, listOf(Moor(0, 0), Moor(Int.MAX_VALUE, 0))))
        for (layer in listOf(0, 1, 5)) {
            val occupied = river.withCell(2, layer, 3, CellType.HOUSE)
            assertSame(occupied, Waterways.carve(occupied, stroke))
        }
        assertSame(high, Waterways.carve(high, straight))
    }

    @Test fun snapshotsFreezeBridgeMapsAndUndoLevelOnlyEdits() {
        val levels = mutableMapOf(center to 0)
        val low = river.withCanal(Canal(start, goal, levels))
        val originalHash = low.hashCode()
        levels[center] = 2
        assertEquals(originalHash, low.hashCode())
        assertEquals(Waterways.bridge(river, center, 0), low)
        val high = Waterways.bridge(low, center, 2)
        assertNotEquals(low, high)
        val snapshot = IsleSnapshot(low, "canal", "水巷", IsleStyle.JIANGNAN, TimeOfDay.DAY)
        val history = IsleSnapshotHistory(snapshot)
        assertTrue(history.commit(snapshot.copy(grid = high)))
        assertTrue(Waterways.route(history.undo()!!.grid).isEmpty())
        assertEquals(straight, Waterways.route(history.redo()!!.grid))
    }

    @Test fun legacyJsonAndCodeStayCompatible() {
        val legacy = blueprint(IsleGrid.empty().withCell(0, 0, 0, CellType.WATER))
        val json = IsleExporter.exportJson(legacy)
        assertFalse(json.contains("\"canal\""))
        assertEquals("ISLE-726BD194", IsleExporter.computeBlueprintCode(legacy))
        assertEquals(legacy, IsleExporter.importJson(json).getOrThrow())
        val loose = """{"cells":[null,{"x":12,"y":0,"z":0,"type":"stone"},{"type":"unknown"}]}"""
        assertEquals(IsleGrid.empty(), IsleExporter.importJson(loose).getOrThrow().grid)
    }

    @Test fun schemaTwoRoundTripsOrderedBridgesAndIncludesDocksInCode() {
        val other = Moor(3, 2)
        val grid = river.withCell(2, 0, 2, CellType.STONE).withCell(4, 0, 2, CellType.STONE)
        val first = grid.withCanal(Canal(start, goal, mapOf(center to 2, other to 1)))
        val second = grid.withCanal(Canal(start, goal, mapOf(other to 1, center to 2)))
        fun code(g: IsleGrid) = IsleExporter.computeBlueprintCode(blueprint(g))
        val raw = IsleExporter.exportJson(blueprint(first))
        assertEquals(raw, IsleExporter.exportJson(blueprint(second)))
        val loaded = IsleExporter.importJson(raw).getOrThrow()
        assertEquals(2, loaded.schemaVersion)
        assertEquals(first, loaded.grid)
        val removed = loaded.copy(grid = first.withCanal(null))
        val legacy = IsleExporter.importJson(IsleExporter.exportJson(removed)).getOrThrow()
        assertEquals(removed.copy(schemaVersion = 1), legacy)
        assertEquals(code(first), code(second))
        assertNotEquals(code(first), code(Waterways.bridge(first, other, 2)))
        assertNotEquals(code(first), code(first.withCanal(Canal(goal, start, first.canal!!.bridges))))
        assertNotEquals(code(grid), code(grid.withCanal(null)))
        assertEquals(mapOf(center to 2), first.withCell(2, 1, 2, CellType.TREE).canal?.bridges)
    }

    @Test fun malformedCanalsFailInsteadOfSilentlyLosingData() {
        val bridge = """{"x":3,"z":3,"level":2}"""
        val cell = """{"x":3,"y":0,"z":1,"type":"water"}"""
        val cells = river.nonEmptyCells().joinToString(",") { (x, y, z, t) ->
            """{"x":$x,"y":$y,"z":$z,"type":"${t.id}"}"""
        }
        val raw = """{"schemaVersion":2,"cells":[$cells],"canal":{"start":{"x":3,"z":1},"goal":{"x":3,"z":5},"bridges":[$bridge]}}"""
        assertEquals(Waterways.bridge(river, center, 2), IsleExporter.importJson(raw).getOrThrow().grid)
        for (bad in listOf(
            raw.replace("Version\":2", "Version\":1"),
            raw.replace("\"cells\":", "\"width\":11,\"cells\":"),
            raw.replace("\"cells\":", "\"style\":\"unknown\",\"cells\":"),
            raw.replace(bridge, "$bridge,$bridge"),
            raw.replace(bridge, "null"),
            raw.replace(bridge, """{"x":3,"z":3}"""),
            raw.replace(bridge, """{"x":3,"z":3,"level":1,"level":2}"""),
            raw.replace(bridge, """{"x":3,"z":3,"level":"2"}"""),
            raw.replace(bridge, """{"x":3,"z":3,"level":3}"""),
            raw.replace(bridge, """{"x":3,"y":1,"z":3,"level":2}"""),
            raw.replace(bridge, """{"x":3,"z":1,"level":2}"""),
            raw.replace("\"z\":5}", "\"z\":1}"),
            raw.replace("\"z\":5}", "\"z\":10}"),
            raw.replace("\"z\":5}", "\"z\":5.1}"),
            raw.replace("\"z\":5}", "\"z\":0}"),
            raw.replace(cell, "$cell,$cell"),
            raw.replace(cell, """$cell,{"x":10,"y":0,"z":1,"type":"stone"}"""),
            raw.replace(cell, """$cell,{"x":3,"y":1,"z":1,"type":"stone"}"""),
            raw.replace("stone", "tree"),
            raw.replace("stone", "unknown"),
        )) {
            assertNotEquals(raw, bad)
            assertTrue(bad, IsleExporter.importJson(bad).isFailure)
        }
    }
}
