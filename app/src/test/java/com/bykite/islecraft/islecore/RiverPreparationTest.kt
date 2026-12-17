package com.bykite.islecraft.islecore

import org.junit.Assert.*
import org.junit.Test

class RiverPreparationTest {
    private val town = IslePresets.LANTERN_REACH.grid

    @Test fun onlyANewRouteGetsImmediatePreparation() {
        val edit = CanalStroke(town, Moor(4,4), true)
        edit.update(Moor(6,4), 0f)
        assertTrue(edit.preparationDelayMs() >= 300)
        edit.update(Moor(6,6), 0f)
        edit.update(Moor(5,6), 0f)
        assertTrue(edit.preparationDelayMs() < 60)
        val bypass = requireNotNull(edit.riverPreview)
        edit.update(Moor(5,7), 0f)
        assertSame(bypass, edit.riverPreview)
    }

    @Test fun prebuiltTerrainCannotBeUsedAfterAnotherStrokeOrAnUndo() {
        val edit = CanalStroke(town, Moor(4,4), true)
        assertNull(edit.riverPreview)
        edit.update(Moor(6,4), 0f)
        val first = requireNotNull(edit.riverPreview)
        val before = IsleGrammarEngine.build(town)
        val preview = PreparedRiver.build(town, before, first)
        assertNotNull(preview.match(town, before, first))
        assertNull(preview.match(town, before.copy(), first))
        edit.update(Moor(6,6), 0f)
        val last = requireNotNull(edit.riverPreview)
        assertNull(preview.match(town, before, last))
        assertNull(preview.match(last, before, first))
        assertSame(last, edit.release(town,true))
        assertNull(edit.riverPreview)
    }

    @Test fun blockedAndCancelledPathsDoNotStageTerrain() {
        val edit = CanalStroke(town, Moor(4,4), true)
        edit.update(Moor(2,4), 0f)
        assertNull(edit.riverPreview)
        edit.update(Moor(4,4), 0f)
        edit.update(Moor(6,4), 0f)
        assertNotNull(edit.riverPreview)
        assertNull(edit.release(town,false))
        assertNull(edit.riverPreview)
    }
}
