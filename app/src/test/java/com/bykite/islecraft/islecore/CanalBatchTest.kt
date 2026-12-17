package com.bykite.islecraft.islecore

import org.junit.Assert.*
import org.junit.Test

class CanalBatchTest {
    private val town = IslePresets.LANTERN_REACH.grid
    private val bypass = listOf(Moor(4,4), Moor(6,4), Moor(6,6), Moor(5,6))

    private fun checkFull(grid: IsleGrid, actual: IsleBuildResult) {
        val expected = IsleGrammarEngine.build(grid)
        assertEquals(expected.metrics.copy(buildTimeMs = 0.0), actual.metrics.copy(buildTimeMs = 0.0))
        assertEquals(expected.batches.size, actual.batches.size)
        for ((i, mesh) in expected.batches.withIndex()) {
            assertTrue("batch $i ${mesh.bucket}", mesh.sameContentAs(actual.batches[i]))
        }
    }

    @Test fun bothBanksAndUndoMatchFreshBatchesAndExportMeshes() {
        val base = IsleGrammarEngine.build(town)
        for (cell in town.nonEmptyCells()) {
            if (cell.y != 0 || town.get(cell.x, 0, cell.z) != CellType.STONE) continue
            val carved = Waterways.carve(town, listOf(Moor(cell.x,cell.z)))
            if (carved == town) continue
            val result = IsleGrammarEngine.update(town, base, carved)
            assertSame(base.skyline, result.skyline)
            checkFull(carved, result)
            // Bypass the one-step undo cache to exercise reverse regeneration.
            val restored = IsleGrammarEngine.update(carved, result.copy(), town)
            checkFull(town, restored)
            for (type in MaterialBucket.entries) {
                assertTrue(base.bucket(type).sameContentAs(restored.bucket(type)))
            }
        }
    }

    @Test fun newWaterBesideAGroundPavilionAddsTheMissingRailing() {
        val bank = town.withCell(5,0,3,CellType.PAVILION)
        val channel = Waterways.carve(bank, listOf(Moor(6,3)))
        assertNotEquals(bank, channel)
        val result = IsleGrammarEngine.update(bank, IsleGrammarEngine.build(bank), channel)
        checkFull(channel, result)
        checkFull(bank, IsleGrammarEngine.update(channel, result.copy(), bank))
    }

    @Test fun changedShorelineOrSupportsRebuildTheSkyline() {
        val base = IsleGrammarEngine.build(town)
        for (target in listOf(
            Waterways.carve(town, listOf(Moor(8,4))),
            town.withCell(4,0,1,CellType.WATER),
            town.withCell(6,1,4,CellType.PAVILION)
        )) {
            assertNotEquals(town, target)
            val result = IsleGrammarEngine.update(town, base, target)
            assertNotSame(base.skyline, result.skyline)
            checkFull(target, result)
        }
    }

    @Test fun diggingTheBypassOnlyUploadsMutableBanks() {
        val base = IsleGrammarEngine.build(town)
        val dug = Waterways.carve(town, bypass)
        val result = IsleGrammarEngine.update(town, base, dug)
        checkFull(dug, result)
        val dirty = result.batches.filterIndexed { i, mesh -> !mesh.sameContentAs(base.batches[i]) }
        val sent = dirty.sumOf { it.vertexCount }
        val peak = dirty.maxOf { it.vertexCount }
        val report = "Canal bypass $sent vertices, peak $peak, " +
            dirty.joinToString { "${it.bucket}=${it.vertexCount}" }
        println(report)
        assertTrue(report, sent < 18500 && peak < 4800)
        assertSame(base.skyline, result.skyline)
    }
}
