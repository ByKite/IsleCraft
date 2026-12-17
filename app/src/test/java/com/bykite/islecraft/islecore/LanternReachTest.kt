package com.bykite.islecraft.islecore

import org.junit.Assert.*
import org.junit.Test

class LanternReachTest {
    private val town = IslePresets.LANTERN_REACH.grid
    private val bridge = Moor(4, 5)

    @Test fun rotatedAndScaledProjection() {
        val cell = IsleSpec.CELL_SIZE
        for (yaw in listOf(0.0, Math.PI/2, Math.PI, -Math.PI/2)) {
            val ray = Vec3(kotlin.math.sin(yaw).toFloat(), -1f, kotlin.math.cos(yaw).toFloat()).normalized()
            for (scale in listOf(0.60f, 1f, 1.55f)) for (x in 0..9) for (z in 0..9) {
                val center = Vec3((x-4.5f)*cell, cell*0.5f, (z-4.5f)*cell)
                val sample = (center + ray*0.2f)*scale
                assertEquals(Moor(x,z), Waterways.pick(sample*(1f/scale), ray, 0))
                assertEquals(Moor(x,z), Waterways.pick(center, null, 0))
            }
        }
    }

    @Test fun spatialStroke() {
        val other = Moor(4, 3)
        assertEquals(other, Waterways.span(town, Moor(3, 3), Moor(5, 3)))
        assertEquals(other, Waterways.span(town, Moor(5, 3), Moor(3, 3)))
        assertEquals(other, Waterways.span(town, Moor(3, 3), Moor(5, 4)))
        assertNull(Waterways.span(town, Moor(3, 3), Moor(5, 2)))
        val miss = CanalStroke(town, other, false)
        assertFalse(miss.lifting)
        miss.update(other, 0.08f)
        assertNull(miss.release(town, true))
        assertNull(Waterways.span(town, Moor(3, 3), Moor(3, 3)))
        assertNull(Waterways.span(town, Moor(3, 3), Moor(4, 4)))
        assertEquals(0, Waterways.lift(0, 0.009f))
        assertEquals(1, Waterways.lift(0, 0.025f))
        assertEquals(2, Waterways.lift(0, 0.05f))
        assertEquals(0, Waterways.lift(2, -0.09f))
        val trace = Waterways.trace(listOf(Moor(4, 3), Moor(6, 4)))
        assertEquals(4, trace.size)
        val meshes = IsleGrammarEngine.boatMeshes() + listOf(
            IsleAmbientMeshes.lanternHandle(), IsleAmbientMeshes.strokePreview(trace),
            IsleAmbientMeshes.strokePreview(setOf(bridge), true, 2),
            IsleAmbientMeshes.strokePreview(setOf(other), false, 0))
        for (mesh in meshes) {
            assertFalse(mesh.isEmpty)
            assertTrue(mesh.positions.all { it.isFinite() })
            assertTrue(mesh.triangleIndices.all { it in 0 until mesh.vertexCount })
        }
    }

    @Test fun arrivalWindowsFollowHouses() {
        val one = town.withCell(3, 0, 2, CellType.STONE)
        val none = one.withCell(5, 0, 2, CellType.STONE)
        assertEquals(16, IsleGrammarEngine.dockLights(town).triangleCount)
        assertEquals(8, IsleGrammarEngine.dockLights(one).triangleCount)
        assertTrue(IsleGrammarEngine.dockLights(none).isEmpty)
        assertTrue(IsleGrammarEngine.dockLights(IslePresets.MISTY_JIANGNAN.grid).isEmpty)
    }

    @Test fun hoverHintsDoNotBuildAndBackingUpRepairsTheRiver() {
        val bank = CanalStroke(town, Moor(3,3), false)
        assertTrue(bank.update(Moor(4,3), 0f))
        assertNotNull(bank.preview())
        assertNull(bank.release(town,true))
        val trace = CanalStroke(town,Moor(4,4),true)
        trace.update(Moor(5,4),0f)
        trace.update(Moor(5,2),0f)
        assertTrue(trace.blocked)
        trace.update(Moor(5,4),0f)
        assertFalse(trace.blocked)
        val result = trace.release(town,true)!!
        assertEquals(CellType.WATER, result.get(5,0,4))
        assertEquals(CellType.STONE, result.get(5,0,3))
        val lift = CanalStroke(town,bridge,false)
        assertFalse(lift.update(null,0.01f))
        assertEquals(0.048f, lift.handleRise(bridge)!!, 0.0001f)
        assertNull(lift.release(town,true))
    }

    @Test fun gripDoesNotChatterOrCommitAnInvalidStroke() {
        val lift = CanalStroke(town, bridge, false)
        assertFalse(lift.update(null, 0.013f))
        assertTrue(lift.update(null, 0.018f))
        repeat(20) {
            assertFalse(lift.update(null, 0.011f))
            assertFalse(lift.update(null, 0.015f))
        }
        assertTrue(lift.update(null, 0.007f))
        assertTrue(lift.update(null, 0.05f))
        assertFalse(lift.update(null, 0.036f))
        assertEquals(2, lift.release(town, true)!!.canal!!.bridges[bridge])
        val bad = CanalStroke(town, Moor(4,4), true)
        bad.update(Moor(2,4), 0f)
        assertTrue(bad.blocked)
        assertSame(town, bad.release(town, true))
        val good = CanalStroke(town, Moor(4,4), true)
        good.update(Moor(6,4), 0f)
        assertFalse(good.blocked)
    }

    @Test fun openingTheCanalRetractsTheTeaAwning() {
        fun hasAwning(grid: IsleGrid): Boolean {
            val roof = IsleGrammarEngine.build(grid).bucket(MaterialBucket.ROOF)
            val s = IsleSpec.CELL_SIZE
            return roof.positions.indices.step(3).any { i ->
                roof.positions[i]/s in 1.08f..1.92f && roof.positions[i+1]/s in 0.88f..0.99f &&
                    roof.positions[i+2]/s in -1.68f..-1.66f
            }
        }
        assertTrue(hasAwning(town))
        val dug = Waterways.carve(town,listOf(Moor(4,4),Moor(6,4)))
        assertFalse(hasAwning(dug))
    }

    @Test fun lampsAndShadowsFollowTheStreet() {
        val grid = IsleGrid.empty().withCell(3,0,2,CellType.STONE).withCell(3,0,1,CellType.HOUSE)
        val (shade, light) = IsleAmbientMeshes.streetLighting(grid)
        assertEquals(2, shade.triangleCount)
        assertEquals(4, light.triangleCount)
        val canal = grid.withCell(3,0,2,CellType.WATER)
        val dark = IsleAmbientMeshes.streetLighting(canal)
        assertTrue(dark.first.isEmpty && dark.second.isEmpty)
    }

    @Test fun aShoalFitsOnlyBeneathOpenWaterAndShadowsFollowBridgeFootprints() {
        assertNull(IsleAmbientMeshes.pond(IsleGrid.empty().withCell(2,0,2,CellType.WATER)))
        val (x,z) = requireNotNull(IsleAmbientMeshes.pond(town))
        for (a in x..x+1) for (b in z..z+1) {
            assertEquals(CellType.WATER, town.get(a,0,b))
            assertEquals(CellType.EMPTY, town.get(a,1,b))
        }
        val koi = IsleAmbientMeshes.koi()
        assertEquals(24, koi.triangleCount)
        for (i in koi.positions.indices step 3) {
            val r = kotlin.math.hypot(koi.positions[i], koi.positions[i+2]) / IsleSpec.CELL_SIZE
            assertTrue(r < 0.89f)
            assertTrue(koi.positions[i+1] / IsleSpec.CELL_SIZE + 0.358f < 0.386f)
        }
        val low = IsleAmbientMeshes.streetLighting(town).first
        val raised = IsleAmbientMeshes.streetLighting(Waterways.bridge(town, bridge, 2)).first
        assertTrue(low.sameContentAs(raised))
        val gone = IsleAmbientMeshes.streetLighting(Waterways.bridge(town, bridge, null)).first
        assertEquals(low.triangleCount - 2, gone.triangleCount)
    }

    @Test fun gardenAndMovingPartsFitTheDiorama() {
        val scene = IsleGrammarEngine.build(town)
        assertTrue(scene.metrics.totalTriangles < 40000)
        val water = IsleAmbientMeshes.sheen(town)
        assertFalse(water.isEmpty)
        val s = IsleSpec.CELL_SIZE
        for (i in water.positions.indices step 3) {
            val x = (water.positions[i]/s + 5f).toInt()
            val z = (water.positions[i+2]/s + 5f).toInt()
            assertEquals(CellType.WATER, town.get(x,0,z))
        }
        for (mesh in IsleAmbientMeshes.walker() + IsleAmbientMeshes.wake() + water) {
            assertTrue(mesh.positions.all { it.isFinite() })
            assertTrue(mesh.triangleIndices.all { it in 0 until mesh.vertexCount })
            assertTrue(mesh.triangleCount in 1..500)
        }
    }

    @Test fun dragDraftAndCancellation() {
        val lift = CanalStroke(town, bridge, false)
        assertTrue(lift.update(null, 0.025f))
        val mid = lift.preview()!!
        repeat(100) { assertFalse(lift.update(null, 0.025f)) }
        assertTrue(lift.update(null, 0.05f))
        assertTrue(lift.preview()!!.triangleCount > mid.triangleCount)
        assertTrue(Waterways.route(town).isEmpty())
        val open = lift.release(town, true)!!
        assertNull(lift.release(town, true))
        assertTrue(Waterways.route(open).isNotEmpty())
        val bank = CanalStroke(open, Moor(3, 3), false)
        bank.update(Moor(5, 3), 0f)
        assertNotNull(bank.preview())
        bank.update(Moor(3, 3), 0f)
        assertNull(bank.preview())
        assertNull(bank.release(open, true))
        val span = CanalStroke(open, Moor(5, 3), false)
        span.update(Moor(3, 3), 0f)
        assertTrue(Waterways.route(span.release(open, true)!!).isEmpty())
        val river = CanalStroke(town, Moor(4, 4), true)
        river.update(Moor(6,4), 0f)
        assertNull(river.release(open, true))
        assertNull(river.release(town, true))
        val interrupted = CanalStroke(town, Moor(4,4), true)
        interrupted.update(Moor(6,4), 0f)
        assertNull(interrupted.release(town, false))
        assertNull(interrupted.release(town, true))
        val outside = CanalStroke(town, Moor(4,4), true)
        outside.update(Moor(-1,4), 0f)
        assertNull(outside.preview())
        assertNull(outside.release(town, true))
    }

    @Test fun junctionsFollowEveryConnectedRidgeWithoutCrossingSheets() {
        val s = IsleSpec.CELL_SIZE
        for (mask in listOf(5, 6, 9, 10, 7, 11, 13, 14, 15)) {
            val neighbours = BooleanArray(4) { mask and (1 shl it) != 0 }
            val mesh = BucketMeshBuilder(MaterialBucket.ROOF)
            IsleGrammarEngine.emitJunction(mesh, 0f, 0f, 0f, s, 0.46f*s, neighbours)
            val data = mesh.build()
            val vertices = data.positions.asList().chunked(3)
            var area = 0f
            for ((i,j,k) in data.triangleIndices.asList().chunked(3)) {
                val a = vertices[i]
                val b = vertices[j]
                val c = vertices[k]
                if (maxOf(a[1], b[1], c[1]) > 0.461f*s) continue
                if (minOf(a[1], b[1], c[1]) > 0.44f*s) continue
                val twice = (b[2]-a[2])*(c[0]-a[0]) - (b[0]-a[0])*(c[2]-a[2])
                assertTrue("upward slope $mask", twice > 0f)
                area += twice*0.5f
            }
            assertEquals("single coverage $mask", s*s, area, 1e-7f)
            for ((i, d) in listOf(-1 to 0, 1 to 0, 0 to -1, 0 to 1).withIndex()) {
                assertEquals(neighbours[i], vertices.any { (x,y,z) ->
                    x == d.first*0.5f*s && z == d.second*0.5f*s && y == 0.46f*s
                })
            }
        }
    }

    @Test fun swappingLandingsForSpansKeepsTheTownAndMatchesAFullBuild() {
        val none = Waterways.bridge(town, bridge, null)
        val pair = Waterways.bridge(town, Moor(4,3), 0)
        for (before in listOf(none,town,pair)) for (after in listOf(none,town,pair)) {
            if (before == after) continue
            val initial = IsleGrammarEngine.build(before)
            val fast = IsleGrammarEngine.update(before, initial, after)
            val full = IsleGrammarEngine.build(after)
            assertSame(initial.fixed, fast.fixed)
            assertEquals(full.metrics.copy(buildTimeMs=0.0),fast.metrics.copy(buildTimeMs=0.0))
            for (bucket in MaterialBucket.entries) assertTrue(full.bucket(bucket).sameContentAs(fast.bucket(bucket)))
        }
    }

    @Test fun incrementalMatchesFullRebuild() {
        val second = Waterways.bridge(town, Moor(4,3), 0)
        for (base in listOf(town, second)) {
            val prev = IsleGrammarEngine.build(base)
            for (height in 1..2) {
                val next = Waterways.bridge(base, bridge, height)
                val fast = IsleGrammarEngine.update(base, prev, next)
                val full = IsleGrammarEngine.build(next)
                assertSame(prev.fixed, fast.fixed)
                assertEquals(full.metrics.copy(buildTimeMs = 0.0), fast.metrics.copy(buildTimeMs = 0.0))
                for (b in MaterialBucket.entries) assertTrue(full.bucket(b).sameContentAs(fast.bucket(b)))
                val modified = next.withCell(0,0,0,CellType.HOUSE)
                assertNotSame(prev.fixed, IsleGrammarEngine.update(base, prev, modified).fixed)
            }
        }
    }

    @Test fun bridgeEditsKeepStaticMeshesAndExportWholeGeometry() {
        val initial = IsleGrammarEngine.build(town)
        val raised = IsleGrammarEngine.build(Waterways.bridge(town, bridge, 2))
        val empty = IsleGrammarEngine.build(Waterways.bridge(town, bridge, null))
        for (b in MaterialBucket.entries) assertTrue(initial.fixed.getValue(b).sameContentAs(raised.fixed[b]))
        for (scene in listOf(initial, raised, empty, IsleGrammarEngine.build(IslePresets.MISTY_JIANGNAN.grid))) {
            assertEquals(initial.batches.map { it.bucket }, scene.batches.map { it.bucket })
            assertEquals(scene.metrics.totalTriangles, scene.batches.sumOf { it.triangleCount })
            assertEquals(scene.metrics.totalTriangles, scene.buckets.values.sumOf { it.triangleCount })
            for (mesh in scene.buckets.values) assertTrue(mesh.triangleIndices.all { it in 0 until mesh.vertexCount })
        }
        val dirty = initial.batches.indices.filter { !initial.batches[it].sameContentAs(raised.batches[it]) }
        assertTrue(dirty.sumOf { raised.batches[it].vertexCount } < raised.metrics.totalVertices / 10)
        val obj = IsleExporter.exportObj(raised)
        assertEquals(raised.metrics.totalTriangles, obj.lineSequence().count { it.startsWith("f ") })
    }

    @Test fun turningAndReturnTrip() {
        val path = listOf(Moor(4, 7), Moor(4, 6), Moor(5, 6))
        val trip = Crossing(path, 1000L)
        assertEquals(135f, trip.at(1720L).yaw, 0.01f)
        val mid = trip.at(2020L)
        trip.reverse(2020L)
        assertEquals(mid.x, trip.at(2020L).x, 0.0001f)
        assertFalse(trip.at(3039L).arrived)
        assertTrue(trip.at(3040L).arrived)
        assertEquals(7f, trip.at(3040L).z, 0f)
        trip.reverse(4900L)
        assertEquals(7f, trip.at(4900L).z, 0f)
        assertEquals(5f, trip.at(6340L).x, 0f)
    }

    @Test fun firstCrossing() {
        assertTrue(Waterways.route(town).isEmpty())
        val mid = Waterways.bridge(town, bridge, 1)
        assertTrue(Waterways.route(mid).isEmpty())
        val lifted = Waterways.bridge(mid, bridge, 2)
        assertEquals((7 downTo 2).map { Moor(4, it) }, Waterways.route(lifted))
        val path = Waterways.route(lifted)
        assertEquals(6.5f, boatPose(path, 360).z, 0.001f)
        assertFalse(boatPose(path, 3599).arrived)
        assertTrue(boatPose(path, 3600).arrived)
        assertEquals(2f, boatPose(path, 9000).z, 0.001f)
        val original = IsleGrammarEngine.build(town)
        val changed = IsleGrammarEngine.build(lifted)
        assertEquals(1, original.metrics.archBridgeCount)
        assertNotEquals(original.bucket(MaterialBucket.WALL).contentHash, changed.bucket(MaterialBucket.WALL).contentHash)
        val second = Waterways.bridge(lifted, Moor(4, 3), 0)
        assertEquals(2, IsleGrammarEngine.build(second).metrics.archBridgeCount)
        assertTrue(Waterways.route(second).isEmpty())
        assertTrue(Waterways.route(Waterways.bridge(second, Moor(4, 3), 2)).isNotEmpty())
    }

    @Test fun preparedLiftMatchesOnlyTheFirstVisibleHandle() {
        val high = Waterways.bridge(town, bridge, 2)
        assertTrue(IsleGrammarEngine.firstLift(high).isEmpty())
        assertTrue(IsleGrammarEngine.firstLift(IsleGrid.empty()).isEmpty())
        val next = Moor(4,3)
        for ((before, after) in listOf(town to high,
            Waterways.bridge(high,next,1) to Waterways.bridge(high,next,2))) {
            val prepared = IsleGrammarEngine.firstLift(before)
            for ((type,mesh) in IsleGrammarEngine.build(after).bridges)
                assertTrue(mesh.sameContentAs(prepared[type]))
        }
    }

    @Test fun reversalsReuseOnlyCurrentTerrainAndBypassLeavesSkylineAlone() {
        val base = IsleGrammarEngine.build(town)
        val high = Waterways.bridge(town, bridge, 2)
        val raised = IsleGrammarEngine.update(town, base, high)
        val low = IsleGrammarEngine.update(high, raised, town)
        assertSame(base.bridges, low.bridges)
        val dug = Waterways.carve(town, listOf(Moor(4,4), Moor(6,4), Moor(6,6), Moor(5,6)))
        val edited = IsleGrammarEngine.update(town, low, dug)
        assertNull(edited.lastSpan)
        val restored = IsleGrammarEngine.update(dug, edited, town)
        assertSame(low.fixed, restored.fixed)
        assertNull(restored.lastTerrain?.second?.lastTerrain)
        assertSame(edited.fixed, IsleGrammarEngine.update(town, restored, dug).fixed)
        val other = Waterways.carve(town, listOf(Moor(4,4),Moor(5,4)))
        assertNotSame(edited.fixed, IsleGrammarEngine.update(town, restored, other).fixed)
        assertTrue(base.skyline.values.sumOf { it.vertexCount } > base.metrics.totalVertices / 3)
        for ((type, mesh) in base.skyline) assertTrue(mesh.sameContentAs(edited.skyline[type]))
        assertEquals(edited.metrics.totalVertices, edited.buckets.values.sumOf { it.vertexCount })
        val after = IsleGrammarEngine.update(dug, edited, Waterways.bridge(dug, bridge, 2))
        assertNotSame(raised.bridges, after.bridges)
    }

    @Test fun bypassKeepsTheLowBridge() {
        val edit = Waterways.carve(town, listOf(Moor(4, 4), Moor(6, 4), Moor(6, 6), Moor(5, 6)))
        val route = Waterways.route(edit)
        assertEquals(town.canal, edit.canal)
        assertTrue(Moor(6, 5) in route && bridge !in route)
        assertEquals(town, Waterways.carve(town, listOf(Moor(4,4), Moor(1,4))))
        val bp = IsleBlueprint(name = "晚渡", style = IsleStyle.JIANGNAN, timeOfDay = TimeOfDay.DUSK, grid = edit)
        assertEquals(edit, IsleExporter.importJson(IsleExporter.exportJson(bp)).getOrThrow().grid)
    }
}
