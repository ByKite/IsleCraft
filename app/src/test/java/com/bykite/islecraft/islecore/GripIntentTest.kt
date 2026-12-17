package com.bykite.islecraft.islecore

import com.bykite.islecraft.islecore.GripIntent.Choice.*
import org.junit.Assert.*
import org.junit.Test

class GripIntentTest {
    private val town = IslePresets.LANTERN_REACH.grid
    private val bridge = Moor(4, 5)
    private val miss = Moor(4, 4)
    private val bank = Moor(3, 3)
    private val gap = Moor(4, 3)

    @Test fun controllerStartsOneRowOffStillNeedARealCrossing() {
        val lifted = Waterways.bridge(town, bridge, 2)
        for (start in listOf(Moor(4, 4), Moor(3, 2))) {
            val grip = GripIntent(lifted, start, null, false)
            assertEquals(BANK, grip.choose(0.032f, -0.005f, false))
            val span = requireNotNull(grip.span)
            assertEquals(bank, span.from)
            val edit = CanalStroke(lifted, span.from, false)
            val far = Moor(start.x + 2, start.z)
            edit.update(span.landing(far, 0.35f), 0f)
            assertNull(edit.preview())
            assertTrue(edit.update(span.landing(far, 1.9f), 0f))
            assertEquals(mapOf(bridge to 2, gap to 0), edit.release(lifted, true)?.canal?.bridges)
            val retreat = CanalStroke(lifted, span.from, false)
            retreat.update(span.landing(Moor(5, 3), 1.7f), 0f)
            retreat.update(span.landing(start, 0f), 0f)
            assertNull(retreat.release(lifted, true))
            val cancel = CanalStroke(lifted, span.from, false)
            cancel.update(span.landing(far, 1.9f), 0f)
            assertNull(cancel.release(lifted, false))
        }
    }

    @Test fun projectedUpperStoreyCrossingNeedsBothABankAndFullTravel() {
        val lifted = Waterways.bridge(town, bridge, 2)
        val roof = Moor(3, 1)
        val grip = GripIntent(lifted, roof, null, false)
        assertEquals(BANK, grip.choose(0.032f, -0.005f, false))
        val span = requireNotNull(grip.span)
        assertEquals(bank, span.from)
        assertEquals(bank, span.landing(Moor(5, 1), 0.8f))
        assertEquals(Moor(5, 3), span.landing(Moor(5, 1), 1.85f))
        assertEquals(Moor(5, 3), span.landing(Moor(5, 2), 1.85f))
        assertEquals(bank, span.landing(Moor(5, 5), 1.85f))
        assertEquals(ORBIT, GripIntent(lifted, roof, null, false).choose(-0.032f, 0f, false))
        assertEquals(ORBIT, GripIntent(lifted, roof, null, false).choose(0.01f, 0.03f, false))
        val flat = lifted.withCell(3, 1, 1, CellType.EMPTY)
        assertEquals(ORBIT, GripIntent(flat, roof, null, false).choose(0.032f, 0f, false))
        assertEquals(ORBIT, GripIntent(lifted, Moor(7, 2), null, false).choose(0.032f, 0f, false))
    }

    @Test fun onlyAnUnambiguousSpanInTheDragDirectionCanCatch() {
        val above = Moor(3, 2)
        assertEquals(ORBIT, GripIntent(town, above, null, false).choose(-0.025f, 0f, false))
        assertEquals(ORBIT, GripIntent(town, miss, null, false).choose(0.025f, 0.024f, false))
        assertEquals(ORBIT, GripIntent(town, Moor(0, 0), null, false).choose(0.025f, 0f, false))
        assertEquals(ORBIT, GripIntent(Waterways.bridge(town, gap, 1), miss, null, false).choose(0.025f, 0f, false))
        assertEquals(ORBIT, GripIntent(Waterways.bridge(town, bridge, null), miss, null, false).choose(0.025f, 0f, false))
        val reverse = GripIntent(town, miss, null, false, Vec3(-1f, 0f, 0f))
        assertEquals(BANK, reverse.choose(0.025f, 0f, false))
        assertEquals(Moor(5, 3), reverse.span?.from)
        assertEquals(bank, reverse.span?.landing(Moor(3, 4), 1.6f))
        assertEquals(Moor(5, 3), reverse.span?.landing(Moor(3, 4), -1.6f))
        val exact = GripIntent(town, bank, null, false)
        assertEquals(BANK, exact.choose(0.025f, 0f, false))
        assertNull(exact.span)
    }

    @Test fun elevatedLanternProjectsPastTheBridgeOnTheLayer() {
        val cell = IsleSpec.CELL_SIZE
        val lamp = Vec3(-0.5f, 0.95f, 0.5f) * cell
        for (ray in listOf(Vec3(0f, -0.5f, -1f), Vec3(1f, -0.5f, 0f)).map { it.normalized() }) {
            val atLayer = lamp + ray * (-0.45f * cell / ray.y)
            assertNotEquals(bridge, Waterways.pick(atLayer, null, 0))
            assertTrue(GripIntent.near(atLayer, ray, lamp))
            assertTrue(GripIntent.near(lamp + ray * 0.45f, ray, lamp))
            assertFalse(GripIntent.near(atLayer + Vec3(0f, cell, 0f), ray, lamp))
            assertFalse(GripIntent.near(lamp + ray * 1f, ray, lamp))
        }
    }

    @Test fun obliqueEdgeCanLiftButKeepsHorizontalBankEditsAndNeighbourClear() {
        val ray = Vec3(0f, -0.5f, -1f).normalized()
        val lamp = Vec3(0f, 0f, 0f)
        val edge = Vec3(IsleSpec.CELL_SIZE*0.59f, 0f, 0f) + ray*0.19f
        assertTrue(GripIntent.near(edge, ray, lamp))
        assertFalse(GripIntent.near(edge+Vec3(IsleSpec.CELL_SIZE*0.2f,0f,0f), ray, lamp))
        assertEquals(BANK, GripIntent(town, bank, bridge, true).choose(0.011f, 0.003f, false))
        assertEquals(LIFT, GripIntent(town, bank, bridge, true).choose(0.002f, 0.011f, false))
    }

    @Test fun lateTargetCanRecoverBeforeOrbitAndStillUsesEntireLift() {
        val grip = GripIntent(town, miss, bridge, false)
        assertEquals(WAIT, grip.choose(0.002f, 0.003f, false))
        assertEquals(LIFT, grip.choose(0.003f, 0.009f, true))
        assertEquals(LIFT, grip.choose(0.020f, 0.018f, false))
        val stroke = CanalStroke(town, bridge, false)
        assertFalse(stroke.update(null, 0.009f))
        assertTrue(stroke.update(null, 0.018f))
        assertEquals(1, stroke.release(town, true)?.canal?.bridges?.get(bridge))
    }

    @Test fun orbitNeverAcquiresBridgeMidStrokeAndEmptyWaterCannotLift() {
        val orbit = GripIntent(town, miss, bridge, false)
        assertEquals(ORBIT, orbit.choose(0f, 0.012f, false))
        assertEquals(ORBIT, orbit.choose(0f, 0.05f, true))
        assertEquals(ORBIT, GripIntent(town, miss, gap, true).choose(0f, 0.05f, true))
        assertEquals(BANK, GripIntent(town, gap, bridge, false).choose(0f, 0.05f, false))
        assertEquals(ORBIT, GripIntent(town, miss, bridge, false).choose(0f, 0.05f, true))
    }

    @Test fun aDeliberateDockPullOpensOnlyAnUnambiguousChannel() {
        val canal = requireNotNull(town.canal)
        for (dock in listOf(canal.start, canal.goal)) {
            val pull = GripIntent(town, dock, bridge, false)
            assertTrue(pull.dockLift)
            assertEquals(WAIT,pull.choose(0.001f,0.009f,false))
            assertEquals(LIFT,pull.choose(0.003f,0.029f,false))
            assertEquals(ORBIT,GripIntent(town,dock,bridge,false).choose(0.015f,0.003f,false))
            assertEquals(ORBIT,GripIntent(town,dock,bridge,false).choose(0f,-0.031f,false))
            val two = Waterways.bridge(town,gap,0)
            assertFalse(GripIntent(two,dock,bridge,false).dockLift)
            val open = Waterways.carve(town,listOf(Moor(4,4),Moor(6,4),Moor(6,6),Moor(5,6)))
            assertFalse(GripIntent(open,dock,bridge,false).dockLift)
            val broken = town.withCell(4,0,3,CellType.STONE)
            assertFalse(GripIntent(broken,dock,bridge,false).dockLift)
        }
        assertFalse(GripIntent(town,miss,bridge,false).dockLift)
    }

    @Test fun bankStrokeAndSecondBridgeRetainPriority() {
        assertEquals(BANK, GripIntent(town, bank, bridge, true).choose(0.017f, 0.004f, false))
        assertEquals(BANK, GripIntent(town, bank, bridge, false).choose(0f, 0f, false, 0.05f))
        assertEquals(BANK, GripIntent(town, gap, bridge, true).choose(0f, 0.05f, true))
        assertEquals(LIFT, GripIntent(town, bank, bridge, true).choose(0.002f, -0.030f, false))
        val two = Waterways.bridge(town, gap, 1)
        val stroke = CanalStroke(two, gap, false)
        assertTrue(stroke.update(null, -0.03f))
        assertNull(stroke.release(two, false))
        assertEquals(1, two.canal?.bridges?.get(gap))
    }
}
