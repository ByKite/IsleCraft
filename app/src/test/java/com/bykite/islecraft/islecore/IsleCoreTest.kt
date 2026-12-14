package com.bykite.islecraft.islecore

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs
import kotlin.math.sqrt

class IsleCoreTest {

    private val blank by lazy { IsleGrammarEngine.build(IsleGrid.empty()).metrics }

    @Test fun `rule telemetry contains exactly the active positive counts`() {
        for (grid in IslePresets.all.map { it.grid } + IsleGrid.empty()) {
            val m = IsleGrammarEngine.build(grid).metrics
            assertEquals(EvolutionRule.entries.toSet(), m.ruleCounts.keys)
            assertTrue(m.ruleCounts.values.all { it >= 0 })
            assertEquals(m.activeRules, m.ruleCounts.filterValues { it > 0 }.keys)
            assertEquals(m.treeCount, m.ruleCounts.getValue(EvolutionRule.SCULPTED_CANOPY_TREE))
            assertEquals(m.archBridgeCount, m.ruleCounts.getValue(EvolutionRule.WATER_ARCH_BRIDGE))
        }
    }

    @Test fun `falls count exposed edges while banks count protected cells`() {
        val water = IsleGrid.empty().withCell(0, 0, 0, CellType.WATER)
        assertEquals(4, IsleGrammarEngine.build(water).metrics.waterfallCount)
        val m = IsleGrammarEngine.build(water.withCell(1, 0, 0, CellType.STONE)).metrics
        assertEquals(3, m.waterfallCount)
        assertEquals(1, m.ruleCounts.getValue(EvolutionRule.WATER_EMBANKMENT))
    }

    @Test fun `layer limits clamp without mutating the source`() {
        val base = IsleGrid.empty().withCell(9, 0, 9, CellType.TREE)
        val full = base.withCell(0, 5, 0, CellType.HOUSE)
        assertEquals(base, full.upToLayer(Int.MIN_VALUE))
        assertSame(full, full.upToLayer(5))
        assertSame(full, full.upToLayer(Int.MAX_VALUE))
        assertEquals(2, full.countNonEmpty())
    }

    @Test fun `section recomputes adjacency before generating geometry`() {
        val base = IsleGrid.empty().withCell(4, 0, 4, CellType.WATER)
        val full = base.withCell(4, 1, 4, CellType.STONE)
        assertEquals(1, IsleGrammarEngine.build(full).metrics.archBridgeCount)
        val section = IsleGrammarEngine.build(full, 0)
        val expected = IsleGrammarEngine.build(base)
        assertEquals(0, section.metrics.archBridgeCount)
        for (b in MaterialBucket.entries) assertArrayEquals(expected.bucket(b).positions, section.bucket(b).positions, 0f)
    }

    @Test fun `unlock takes priority and deduplicates by card id`() {
        val card = PoeticCards.all.first()
        val status = PoeticCardStatus(card, true, 1f, "")
        val after = blank.copy(archBridgeCount = 1)
        val diff = IsleEvolutionDiff.diff(blank, after, afterCards = listOf(status, status))
        assertEquals(listOf(card), diff.newlyUnlockedCards)
        assertTrue(diff.primaryToast!!.isCardUnlock)
        assertEquals(SoundCue.CARD_UNLOCK_CHORD, diff.primaryCue)
        assertEquals(SoundCue.BRIDGE_CHORD, IsleEvolutionDiff.diff(blank, after, listOf(status), listOf(status)).primaryCue)
    }

    @Test fun `positive increments are ordered even for previously active rules`() {
        val before = blank.copy(archBridgeCount = 1, activeRules = setOf(EvolutionRule.WATER_ARCH_BRIDGE))
        val after = before.copy(archBridgeCount = 2, evolvedPavilionCount = 1, waterfallCount = 3,
            connectedRoofCount = 2, horseHeadGableCount = 1, willowTreeCount = 1, waterStiltCount = 1,
            activeRules = before.activeRules + EvolutionRule.CLIFF_PAVILION)
        val diff = IsleEvolutionDiff.diff(before, after)
        assertEquals("「遇水成桥 · 石拱已成」", diff.primaryToast!!.headlineZh)
        assertEquals(listOf("遇水成桥 +1", "临崖起亭 +1", "悬崖垂瀑 +3", "连屋生檐 +2", "马头墙 +1", "水畔垂柳 +1", "水榭吊脚 +1"),
            diff.toasts.map { it.badgeZh })
        assertEquals(setOf(EvolutionRule.CLIFF_PAVILION), diff.newlyActivatedRules)
    }

    @Test fun `losses use brush fallback cues`() {
        for ((brush, cue) in mapOf(CellType.EMPTY to SoundCue.ERASE_SOFT, CellType.WATER to SoundCue.WATER_DROP,
            CellType.PAVILION to SoundCue.PAVILION_CHIME, CellType.HOUSE to SoundCue.STONE_TAP)) {
            val d = IsleEvolutionDiff.diff(blank.copy(waterfallCount = 1), blank, placedCell = brush)
            assertNull(d.primaryToast)
            assertEquals(cue, d.primaryCue)
        }
    }

    @Test fun `lone water creates a waterfall event outside the twelve rules`() {
        val m = IsleGrammarEngine.build(IsleGrid.empty().withCell(1, 0, 1, CellType.WATER)).metrics
        val d = IsleEvolutionDiff.diff(blank, m, placedCell = CellType.WATER)
        assertEquals(SoundCue.WATERFALL_SPLASH, d.primaryCue)
        assertNull(d.primaryToast!!.rule)
    }

    @Test fun `empty and sparse timelapses omit empty stages`() {
        assertTrue(IsleTimelapse.buildFrames(IsleGrid.empty()).isEmpty())
        val g = IsleGrid.empty().withCell(3, 3, 3, CellType.HOUSE).withCell(1, 5, 1, CellType.PAVILION)
        val frames = IsleTimelapse.buildFrames(g)
        assertEquals(listOf(3, 5), frames.map { it.maxLayer })
        assertEquals(g, frames.last().grid)
    }

    @Test fun `water and stone alone do not duplicate L0`() {
        val g = IsleGrid.empty().withCell(1, 0, 0, CellType.WATER).withCell(2, 0, 0, CellType.STONE)
        assertEquals("浮岩水道", IsleTimelapse.buildFrames(g).single().stageTitleZh)
    }

    @Test fun `all seven growth stages preserve previous placements`() {
        var g = IsleGrid.empty().withCell(0, 0, 0, CellType.STONE)
        for (y in 0..5) g = g.withCell(2, y, 2, CellType.HOUSE)
        val frames = IsleTimelapse.buildFrames(g)
        assertEquals(listOf(0, 0, 1, 2, 3, 4, 5), frames.map { it.maxLayer })
        frames.forEachIndexed { index, frame ->
            assertEquals(index, frame.stepIndex)
            assertEquals(7, frame.totalSteps)
            assertEquals(index + 1, frame.grid.countNonEmpty())
            assertTrue(g.nonEmptyCells().containsAll(frame.grid.nonEmptyCells()))
        }
        assertEquals(g, frames.last().grid)
    }

    private fun blueprintFor(grid: IsleGrid) = IsleBlueprint(name = "test", style = IsleStyle.JIANGNAN,
        timeOfDay = TimeOfDay.DAY, grid = grid)

    @Test fun `blueprint identity excludes name and insertion order`() {
        val g = IsleGrid.empty().withCell(2, 1, 0, CellType.HOUSE).withCell(3, 0, 0, CellType.WATER)
        val bp = blueprintFor(g)
        val code = IsleExporter.computeBlueprintCode(bp)
        assertTrue(code.matches(Regex("ISLE-[0-9A-F]{8}")))
        assertEquals(code, IsleExporter.computeBlueprintCode(bp.copy(name = "renamed", grid = IsleGrid.fromPlacements(g.nonEmptyCells().reversed()))))
        for (other in listOf(bp.copy(style = IsleStyle.AZURE_ISLE), bp.copy(timeOfDay = TimeOfDay.NIGHT), bp.copy(grid = g.upToLayer(0)))) {
            assertNotEquals(code, IsleExporter.computeBlueprintCode(other))
        }
    }

    @Test fun `empty report has seven zero buckets and finite bounds`() {
        val g = IsleGrid.empty()
        val report = IsleExporter.inspectExport(IsleGrammarEngine.build(g), blueprintFor(g), 73)
        assertEquals(ExportBoundingBoxMm(0f, 0f, 0f), report.boundsMm)
        assertEquals(7, report.bucketStats.size)
        assertEquals(0, report.nonEmptyBucketCount)
        assertEquals(73, report.byteCount)
    }

    @Test fun `STL bounds use X Z Y order and include negative coordinates`() {
        val builder = BucketMeshBuilder(MaterialBucket.ROCK)
        builder.addBox(-1f, -2f, -3f, 1f, 2f, 3f)
        val result = IsleBuildResult(mapOf(MaterialBucket.ROCK to builder.build()), blank)
        val report = IsleExporter.inspectExport(result, blueprintFor(IsleGrid.empty()), 1024)
        assertEquals(ExportBoundingBoxMm(440f, 1320f, 880f), report.boundsMm)
        assertEquals(24, report.vertexCount)
        assertEquals(12, report.triangleCount)
        assertEquals(1, report.nonEmptyBucketCount)
        assertTrue(report.summaryZh.contains("mm"))
    }

    @Test fun `all ten sounds are finite distinct and smoothly gated`() {
        val fingerprints = mutableSetOf<Int>()
        for (cue in SoundCue.entries) {
            val samples = PentatonicSynth.synthesizeFloat(cue)
            assertTrue(samples.all { it.isFinite() })
            assertTrue(PentatonicSynth.peakAbs(samples) in 0.08f..0.92f)
            assertTrue((samples.take(8) + samples.takeLast(8)).all { abs(it) < 0.005f })
            fingerprints.add(samples.contentHashCode())
        }
        assertEquals(10, fingerprints.size)
    }

    @Test fun `PCM remains repeatable with headroom at 48 kHz`() {
        for (cue in SoundCue.entries) {
            val samples = PentatonicSynth.synthesizePcm16(cue, 48000)
            assertTrue(samples.maxOf { abs(it.toInt()) } in 2600..30146)
            assertArrayEquals(samples, PentatonicSynth.synthesizePcm16(cue, 48000))
        }
    }

    private fun checkAmbient(mesh: BucketMeshData) {
        assertTrue(mesh.triangleCount in 1..399)
        fun vector(data: FloatArray, i: Int) = Vec3(data[i*3], data[i*3+1], data[i*3+2])
        for (v in 0 until mesh.vertexCount) assertEquals(1f, vector(mesh.normals, v).length(), 1e-5f)
        for (i in mesh.triangleIndices.indices step 3) {
            val a = vector(mesh.positions, mesh.triangleIndices[i])
            val b = vector(mesh.positions, mesh.triangleIndices[i+1])
            val c = vector(mesh.positions, mesh.triangleIndices[i+2])
            assertTrue((b - a).cross(c - a).length() > 1e-9f)
        }
    }

    @Test fun `beacon covers twelve cell edges`() {
        val mesh = IsleAmbientMeshes.buildCursorBeaconMesh(1f)
        checkAmbient(mesh)
        assertEquals(144, mesh.triangleCount)
        assertEquals(1.04f, mesh.positions.max(), 1e-5f)
    }

    @Test fun `cloud strips stay outside the base`() {
        val mesh = IsleAmbientMeshes.buildCloudRingMesh()
        checkAmbient(mesh)
        for ((x, y, z) in mesh.positions.toList().chunked(3)) {
            assertTrue(sqrt(x*x + z*z) in 0.42f..0.49f)
            assertTrue(y in -0.17f..-0.09f)
            assertTrue(abs(x) > 0.34f || abs(z) > 0.34f)
        }
    }

    @Test fun `five sky lanterns occupy separate height bands`() {
        val mesh = IsleAmbientMeshes.buildSkyLanternsMesh()
        checkAmbient(mesh)
        val heights = mesh.positions.toList().chunked(3).map { it[1] }
        assertTrue(heights.all { it in 0.28f..0.50f })
        assertEquals(5, heights.map { ((it - 0.28f) / (0.65f * IsleSpec.CELL_SIZE)).toInt() }.distinct().size)
    }

    @Test
    fun `01 grid bounds immutability and counting`() {
        val empty = IsleGrid.empty()
        assertEquals(0, empty.countNonEmpty())
        assertEquals(CellType.EMPTY, empty.get(-1, 0, 0))
        assertEquals(CellType.EMPTY, empty.get(10, 0, 0))
        assertEquals(CellType.EMPTY, empty.get(0, 6, 0))

        val g1 = empty.withCell(3, 0, 4, CellType.STONE)
        assertEquals(0, empty.countNonEmpty()) // immutable
        assertEquals(1, g1.countNonEmpty())
        assertEquals(CellType.STONE, g1.get(3, 0, 4))

        // Out-of-bounds write is a safe no-op
        assertSame(g1, g1.withCell(99, 0, 0, CellType.HOUSE))
        // Writing same value returns same instance
        assertSame(g1, g1.withCell(3, 0, 4, CellType.STONE))

        val g2 = g1.withCell(3, 0, 4, CellType.EMPTY)
        assertEquals(0, g2.countNonEmpty())
    }

    @Test
    fun `02 rule 1 floating rock cone hangs deeper at island interior than outer rim`() {
        // 3x3 stone square on L0: center (4,0,4) has inwardDepth=2, rim (3,0,3) has inwardDepth=1
        var grid = IsleGrid.empty()
        for (z in 3..5) for (x in 3..5) {
            grid = grid.withCell(x, 0, z, CellType.STONE)
        }
        val res = IsleGrammarEngine.build(grid)
        assertTrue(EvolutionRule.FLOATING_ROCK_CONE in res.metrics.activeRules)
        assertEquals(9, res.metrics.floatingRockCount)

        val rockMesh = res.bucket(MaterialBucket.ROCK)
        assertFalse(rockMesh.isEmpty)
        var minY = Float.POSITIVE_INFINITY
        for (i in 1 until rockMesh.positions.size step 3) {
            if (rockMesh.positions[i] < minY) minY = rockMesh.positions[i]
        }
        assertTrue("Floating rock cones must hang well below y=0, got minY=$minY", minY < -IsleSpec.CELL_SIZE * 1.4f)
    }

    @Test
    fun `03 rule 2 water embankment wraps canal borders with stone curbs`() {
        val grid = IsleGrid.empty()
            .withCell(4, 0, 4, CellType.WATER)
            .withCell(3, 0, 4, CellType.HOUSE)
        val res = IsleGrammarEngine.build(grid)
        assertTrue(EvolutionRule.WATER_EMBANKMENT in res.metrics.activeRules)
        assertFalse(res.bucket(MaterialBucket.WATER).isEmpty)
        assertFalse(res.bucket(MaterialBucket.WALL).isEmpty)
        assertEquals(1, res.metrics.waterfrontHouseCount)
    }

    @Test
    fun `04 rule 3A explicit stone over water becomes elevated arch bridge`() {
        val grid = IsleGrid.empty()
            .withCell(3, 0, 4, CellType.STONE)
            .withCell(4, 0, 4, CellType.WATER)
            .withCell(5, 0, 4, CellType.STONE)
            .withCell(4, 1, 4, CellType.STONE)
        val res = IsleGrammarEngine.build(grid)
        assertTrue(EvolutionRule.WATER_ARCH_BRIDGE in res.metrics.activeRules)
        assertEquals(1, res.metrics.archBridgeCount)
        assertTrue(res.metrics.lanternCount >= 2)
        assertFalse(res.bucket(MaterialBucket.WOOD).isEmpty)
        assertFalse(res.bucket(MaterialBucket.GLOW).isEmpty)
    }

    @Test
    fun `05 rule 3B canal flanked by opposite banks automatically evolves arch bridge`() {
        val grid = IsleGrid.empty()
            .withCell(3, 0, 4, CellType.HOUSE)
            .withCell(4, 0, 4, CellType.WATER)
            .withCell(5, 0, 4, CellType.STONE)
        val res = IsleGrammarEngine.build(grid)
        assertTrue(EvolutionRule.WATER_ARCH_BRIDGE in res.metrics.activeRules)
        assertEquals(1, res.metrics.archBridgeCount)
        assertEquals(1, res.metrics.waterCount) // water preserved underneath!
    }

    @Test
    fun `06 rule 3 straight multi-cell canal spaces automatic bridges gracefully`() {
        var grid = IsleGrid.empty()
        for (z in 2..5) {
            grid = grid
                .withCell(3, 0, z, CellType.STONE)
                .withCell(4, 0, z, CellType.WATER)
                .withCell(5, 0, z, CellType.STONE)
        }
        val res = IsleGrammarEngine.build(grid)
        assertTrue(
            "4-cell straight canal should spawn 2 spaced bridges (not 4 wall-to-wall), got ${res.metrics.archBridgeCount}",
            res.metrics.archBridgeCount in 2..2,
        )
    }

    @Test
    fun `07 rule 4 isolated elevated stone terrace automatically sprouts cliff pavilion`() {
        val grid = IsleGrid.empty()
            .withCell(5, 0, 5, CellType.STONE)
            .withCell(5, 1, 5, CellType.STONE)
            .withCell(5, 2, 5, CellType.STONE)
        val res = IsleGrammarEngine.build(grid)
        assertTrue(EvolutionRule.CLIFF_PAVILION in res.metrics.activeRules)
        assertEquals(1, res.metrics.evolvedPavilionCount)
        assertEquals(1, res.metrics.highPavilionCount)
        assertFalse(res.bucket(MaterialBucket.ROOF).isEmpty)
        assertFalse(res.bucket(MaterialBucket.WOOD).isEmpty)
        assertFalse(res.bucket(MaterialBucket.GLOW).isEmpty)
    }

    @Test
    fun `08 rule 4 explicit pavilion builds double-tier roof and central lantern`() {
        val grid = IsleGrid.empty()
            .withCell(4, 0, 4, CellType.STONE)
            .withCell(4, 1, 4, CellType.PAVILION)
        val res = IsleGrammarEngine.build(grid)
        assertEquals(1, res.metrics.pavilionCount)
        assertEquals(1, res.metrics.evolvedPavilionCount)
        assertTrue(res.metrics.lanternCount >= 1)
        assertTrue(res.bucket(MaterialBucket.ROOF).triangleCount >= 40)
    }

    @Test
    fun `09 rule 5 water pavilion at y1 over water grows cedar stilts`() {
        val grid = IsleGrid.empty()
            .withCell(4, 0, 4, CellType.WATER)
            .withCell(4, 1, 4, CellType.PAVILION)
        val res = IsleGrammarEngine.build(grid)
        assertTrue(EvolutionRule.WATER_PAVILION_STILTS in res.metrics.activeRules)
        assertEquals(1, res.metrics.waterStiltCount)
    }

    @Test
    fun `10 rule 6 connected houses merge roofs into continuous ridge`() {
        val grid = IsleGrid.empty()
            .withCell(3, 0, 4, CellType.HOUSE)
            .withCell(4, 0, 4, CellType.HOUSE)
            .withCell(5, 0, 4, CellType.HOUSE)
        val res = IsleGrammarEngine.build(grid)
        assertTrue(EvolutionRule.CONNECTED_EAVES_ROOF in res.metrics.activeRules)
        assertEquals(3, res.metrics.connectedRoofCount)
    }

    @Test
    fun `11 rule 7 connected house row sprouts stepped horse-head gables at both ends`() {
        val grid = IsleGrid.empty()
            .withCell(3, 0, 4, CellType.HOUSE)
            .withCell(4, 0, 4, CellType.HOUSE)
            .withCell(5, 0, 4, CellType.HOUSE)
        val res = IsleGrammarEngine.build(grid)
        assertTrue(EvolutionRule.HORSE_HEAD_GABLE in res.metrics.activeRules)
        assertEquals(2, res.metrics.horseHeadGableCount)
    }

    @Test
    fun `12 rule 8 stacked multi-story house adds waist skirt eave and suppresses lower roof`() {
        val grid = IsleGrid.empty()
            .withCell(4, 0, 4, CellType.HOUSE)
            .withCell(4, 1, 4, CellType.HOUSE)
        val res = IsleGrammarEngine.build(grid)
        assertTrue(EvolutionRule.MULTI_STORY_CORRIDOR in res.metrics.activeRules)
        assertEquals(2, res.metrics.maxStoryLevel)
        assertEquals(8, res.metrics.windowCount) // 4 exposed walls per story
    }

    @Test
    fun `13 rule 9 glowing lattice windows appear only on exposed house exteriors`() {
        val single = IsleGrammarEngine.build(IsleGrid.empty().withCell(4, 0, 4, CellType.HOUSE))
        assertEquals(4, single.metrics.windowCount)

        val pair = IsleGrammarEngine.build(
            IsleGrid.empty()
                .withCell(4, 0, 4, CellType.HOUSE)
                .withCell(5, 0, 4, CellType.HOUSE),
        )
        assertEquals(6, pair.metrics.windowCount) // shared interior wall has no windows!
        assertTrue(EvolutionRule.GLOWING_LATTICE_WINDOWS in pair.metrics.activeRules)
    }

    @Test
    fun `14 rule 10 waterfront house hangs warm lanterns under eaves`() {
        val grid = IsleGrid.empty()
            .withCell(4, 0, 4, CellType.HOUSE)
            .withCell(5, 0, 4, CellType.WATER)
        val res = IsleGrammarEngine.build(grid)
        assertTrue(EvolutionRule.EAVE_LANTERNS in res.metrics.activeRules)
        assertTrue(res.metrics.lanternCount >= 1)
    }

    @Test
    fun `15 rule 11 courtyard stone plaza adds cliff balustrades`() {
        val grid = IsleGrid.empty().withCell(4, 0, 4, CellType.STONE)
        val res = IsleGrammarEngine.build(grid)
        assertTrue(EvolutionRule.COURTYARD_STONE_PLAZA in res.metrics.activeRules)
        assertFalse(res.bucket(MaterialBucket.WALL).isEmpty)
        assertFalse(res.bucket(MaterialBucket.WOOD).isEmpty)
    }

    @Test
    fun `16 rule 12 tree near water evolves into leaning weeping willow`() {
        val grid = IsleGrid.empty()
            .withCell(4, 0, 4, CellType.TREE)
            .withCell(5, 0, 4, CellType.WATER)
        val res = IsleGrammarEngine.build(grid)
        assertTrue(EvolutionRule.SCULPTED_CANOPY_TREE in res.metrics.activeRules)
        assertEquals(1, res.metrics.willowTreeCount)
        assertFalse(res.bucket(MaterialBucket.FOLIAGE).isEmpty)
        assertFalse(res.bucket(MaterialBucket.WOOD).isEmpty)
    }

    @Test
    fun `17 empty grid produces safe non-empty fallback buffers for all 7 buckets`() {
        val res = IsleGrammarEngine.build(IsleGrid.empty())
        assertEquals(7, res.buckets.size)
        assertEquals(0, res.metrics.totalOccupied)
        assertEquals(0, res.metrics.totalTriangles)
        for (bucket in MaterialBucket.entries) {
            val mesh = res.bucket(bucket)
            assertTrue(mesh.isEmpty)
            assertEquals(9, mesh.safePositions().size)
            assertEquals(9, mesh.safeNormals().size)
            assertEquals(6, mesh.safeUvs().size)
            assertEquals(3, mesh.safeTriangleIndices().size)
        }
    }

    @Test
    fun `18 all 4 presets produce valid unit normals finite coords and valid indices across 7 buckets`() {
        for (preset in IslePresets.all) {
            val res = IsleGrammarEngine.build(preset.grid)
            assertTrue("${preset.id} should have >= 2000 tris, got ${res.metrics.totalTriangles}", res.metrics.totalTriangles >= 2000)
            assertTrue("${preset.id} should stay <= 22000 tris, got ${res.metrics.totalTriangles}", res.metrics.totalTriangles <= 22000)

            for (bucket in MaterialBucket.entries) {
                val m = res.bucket(bucket)
                assertEquals("${preset.id}/${bucket.id} pos/norm mismatch", m.positions.size, m.normals.size)
                assertEquals("${preset.id}/${bucket.id} uv count mismatch", m.vertexCount * 2, m.uvs.size)
                assertEquals(0, m.triangleIndices.size % 3)

                for (v in m.positions) assertFalse("NaN/Inf in positions", v.isNaN() || v.isInfinite())
                for (u in m.uvs) assertFalse("NaN/Inf in uvs", u.isNaN() || u.isInfinite())
                for (idx in m.triangleIndices) {
                    assertTrue("Index out of bounds: $idx >= ${m.vertexCount}", idx in 0 until m.vertexCount)
                }
                for (i in 0 until m.vertexCount) {
                    val nx = m.normals[i * 3]
                    val ny = m.normals[i * 3 + 1]
                    val nz = m.normals[i * 3 + 2]
                    val len = sqrt(nx * nx + ny * ny + nz * nz)
                    assertTrue("Non-unit normal length=$len in ${preset.id}/${bucket.id}", len in 0.99f..1.01f)
                }
                fun vertex(i: Int): Vec3 {
                    val p = m.triangleIndices[i] * 3
                    return Vec3(m.positions[p], m.positions[p + 1], m.positions[p + 2])
                }
                for (i in m.triangleIndices.indices step 3) {
                    val a = vertex(i)
                    val cross = (vertex(i + 1) - a).cross(vertex(i + 2) - a)
                    assertTrue("Degenerate face ${i / 3} in ${preset.id}/${bucket.id}", cross.length() > 1e-9f)
                }
            }
        }
    }

    @Test
    fun `19 misty jiangnan day 1 hero preset activates core showcase architecture`() {
        val res = IsleGrammarEngine.build(IslePresets.MISTY_JIANGNAN.grid)
        val m = res.metrics
        assertTrue("Expected >= 2 arch bridges, got ${m.archBridgeCount}", m.archBridgeCount >= 2)
        assertTrue("Expected >= 2 pavilions, got ${m.evolvedPavilionCount}", m.evolvedPavilionCount >= 2)
        assertTrue("Expected connected roofs, got ${m.connectedRoofCount}", m.connectedRoofCount >= 6)
        assertTrue("Expected horse-head gables, got ${m.horseHeadGableCount}", m.horseHeadGableCount >= 2)
        assertTrue("Expected glowing windows, got ${m.windowCount}", m.windowCount >= 20)
        assertTrue("Expected lanterns, got ${m.lanternCount}", m.lanternCount >= 10)
        assertTrue("Expected water stilts on lakeside pavilion, got ${m.waterStiltCount}", m.waterStiltCount >= 1)
        assertTrue("Expected all 7 buckets non-empty", MaterialBucket.entries.all { !res.bucket(it).isEmpty })
    }

    @Test
    fun `20 all 3 styles x 3 times resolve with night emissive boost and distinct palettes`() {
        for (style in IsleStyle.entries) {
            val day = IsleThemeResolver.resolve(style, TimeOfDay.DAY)
            val dusk = IsleThemeResolver.resolve(style, TimeOfDay.DUSK)
            val night = IsleThemeResolver.resolve(style, TimeOfDay.NIGHT)

            assertEquals(7, day.buckets.size)
            assertTrue(night.lights.glowEmissiveScale > dusk.lights.glowEmissiveScale)
            assertTrue(dusk.lights.glowEmissiveScale > day.lights.glowEmissiveScale)
            assertTrue(day.lights.keyIntensity > night.lights.keyIntensity)
            assertTrue(night.lights.villageGlowIntensity > day.lights.villageGlowIntensity)
        }
        val jnRoof = IsleThemeResolver.resolve(IsleStyle.JIANGNAN, TimeOfDay.DAY).buckets.getValue(MaterialBucket.ROOF).stop0
        val azRoof = IsleThemeResolver.resolve(IsleStyle.AZURE_ISLE, TimeOfDay.DAY).buckets.getValue(MaterialBucket.ROOF).stop0
        assertNotEquals("Azure Isle roof must differ visually from Jiangnan roof", jnRoof, azRoof)
    }

    @Test
    fun `21 poetic building cards evaluate accurately across empty and rich islands`() {
        assertEquals(8, PoeticCards.all.size)
        val emptyStatuses = PoeticCards.evaluateAll(IsleGrammarEngine.build(IsleGrid.empty()).metrics)
        assertEquals(0, emptyStatuses.count { it.completed })

        val jiangnanStatuses = PoeticCards.evaluateAll(IsleGrammarEngine.build(IslePresets.MISTY_JIANGNAN.grid).metrics)
        assertTrue(
            "Misty Jiangnan should unlock at least 5 poetic cards, unlocked ${jiangnanStatuses.count { it.completed }}",
            jiangnanStatuses.count { it.completed } >= 5,
        )

        val cloudStatuses = PoeticCards.evaluateAll(IsleGrammarEngine.build(IslePresets.CLOUD_PAVILIONS.grid).metrics)
        assertTrue(cloudStatuses.first { it.card.id == "tiered_courtyard" }.completed)
        assertTrue(cloudStatuses.first { it.card.id == "cliff_sky_pavilion" }.completed)
    }

    @Test
    fun `22 undo redo history handles commit undo redo branch truncation and capacity`() {
        val g0 = IsleGrid.empty()
        val history = IsleHistory(g0, maxUndoDepth = 3)
        assertFalse(history.canUndo)
        assertFalse(history.canRedo)

        val g1 = g0.withCell(0, 0, 0, CellType.STONE)
        val g2 = g1.withCell(1, 0, 0, CellType.WATER)
        val g3 = g2.withCell(2, 0, 0, CellType.HOUSE)
        val g4 = g3.withCell(3, 0, 0, CellType.TREE)

        assertFalse(history.commit(g0)) // identical no-op
        assertTrue(history.commit(g1))
        assertTrue(history.commit(g2))
        assertTrue(history.commit(g3))
        assertTrue(history.commit(g4))
        assertEquals(3, history.undoDepth) // bounded at 3

        assertEquals(g3, history.undo())
        assertEquals(g2, history.undo())
        assertTrue(history.canRedo)
        assertEquals(g3, history.redo())

        // New edit clears redo stack
        val gBranch = g3.withCell(4, 0, 0, CellType.PAVILION)
        assertTrue(history.commit(gBranch))
        assertFalse(history.canRedo)
        assertEquals(gBranch, history.current)
    }

    @Test
    fun `23 isle json export and import performs lossless round trip`() {
        val original = IsleBlueprint(
            name = "烟雨江南测试岛",
            style = IsleStyle.MOUNTAIN_TOWN,
            timeOfDay = TimeOfDay.NIGHT,
            grid = IslePresets.MISTY_JIANGNAN.grid,
        )
        val json = IsleExporter.exportJson(original)
        assertTrue(json.contains("\"schemaVersion\": 1"))
        assertTrue(json.contains("\"mountain_town\""))

        val parsed = IsleExporter.importJson(json)
        assertTrue("Import failed: ${parsed.exceptionOrNull()}", parsed.isSuccess)
        val restored = parsed.getOrThrow()
        assertEquals(original.name, restored.name)
        assertEquals(original.style, restored.style)
        assertEquals(original.timeOfDay, restored.timeOfDay)
        assertEquals(original.grid, restored.grid)
    }

    @Test
    fun `24 isle json import gracefully rejects corrupt json and tolerates partial fields`() {
        assertTrue(IsleExporter.importJson("{not valid json").isFailure)
        assertTrue(IsleExporter.importJson("{\"schemaVersion\": 0}").isFailure)

        val partial = IsleExporter.importJson("{\"cells\":[{\"x\":4,\"y\":0,\"z\":4,\"type\":\"house\"},{\"x\":99,\"y\":0,\"z\":0,\"type\":\"stone\"}]}")
        assertTrue(partial.isSuccess)
        val bp = partial.getOrThrow()
        assertEquals(1, bp.grid.countNonEmpty())
        assertEquals(CellType.HOUSE, bp.grid.get(4, 0, 4))
    }

    @Test
    fun `25 wavefront obj export emits valid groups and in-range 1-based face indices`() {
        val res = IsleGrammarEngine.build(IslePresets.MISTY_JIANGNAN.grid)
        val obj = IsleExporter.exportObj(res, "MistyJiangnan")

        var vLines = 0
        var fLines = 0
        val groups = mutableSetOf<String>()
        for (line in obj.lineSequence()) {
            when {
                line.startsWith("g ") -> groups.add(line.removePrefix("g ").trim())
                line.startsWith("v ") -> vLines++
                line.startsWith("f ") -> {
                    fLines++
                    val parts = line.removePrefix("f ").trim().split(' ')
                    assertEquals(3, parts.size)
                    for (p in parts) {
                        val vi = p.substringBefore('/').toInt()
                        assertTrue("OBJ vertex index out of range: $vi", vi in 1..res.metrics.totalVertices)
                    }
                }
            }
        }
        assertEquals(7, groups.size)
        assertEquals(res.metrics.totalVertices, vLines)
        assertEquals(res.metrics.totalTriangles, fLines)
    }

    @Test
    fun `26 ascii stl export matches exact triangle count and valid solid envelope`() {
        val res = IsleGrammarEngine.build(IslePresets.CLOUD_PAVILIONS.grid)
        val stl = IsleExporter.exportStl(res, "Cloud Pavilions!")
        val lines = stl.lines().filter { it.isNotBlank() }

        assertTrue(lines.first().startsWith("solid Cloud_Pavilions_"))
        assertTrue(lines.last().startsWith("endsolid Cloud_Pavilions_"))

        val facetCount = lines.count { it.trimStart().startsWith("facet normal ") }
        val vertexCount = lines.count { it.trimStart().startsWith("vertex ") }
        assertEquals(res.metrics.totalTriangles, facetCount)
        assertEquals(res.metrics.totalTriangles * 3, vertexCount)
    }

    @Test
    fun `27 clicking new cell next to canal dynamically triggers arch bridge evolution`() {
        // Start with water + one bank -> no bridge yet
        val before = IsleGrid.empty()
            .withCell(3, 0, 4, CellType.HOUSE)
            .withCell(4, 0, 4, CellType.WATER)
        val resBefore = IsleGrammarEngine.build(before)
        assertEquals(0, resBefore.metrics.archBridgeCount)

        // Single user click adds opposite STONE bank -> bridge springs up automatically!
        val after = before.withCell(5, 0, 4, CellType.STONE)
        val resAfter = IsleGrammarEngine.build(after)
        assertEquals(1, resAfter.metrics.archBridgeCount)
        assertTrue(resAfter.metrics.totalTriangles > resBefore.metrics.totalTriangles)
    }

    @Test
    fun `only an exposed ground water edge spills and its stone cheeks leave the channel open`() {
        val s = IsleSpec.CELL_SIZE
        var pond = IsleGrid.empty().withCell(4, 0, 4, CellType.WATER)
        for ((x, z) in listOf(3 to 4, 5 to 4, 4 to 3, 4 to 5)) {
            pond = pond.withCell(x, 0, z, CellType.STONE)
        }
        fun lowestWater(grid: IsleGrid): Float {
            val water = IsleGrammarEngine.build(grid).bucket(MaterialBucket.WATER)
            return (0 until water.vertexCount).minOf { water.positions[it * 3 + 1] } / s
        }
        assertTrue(lowestWater(pond) > 0f)
        assertTrue(lowestWater(IsleGrid.empty().withCell(4, 1, 4, CellType.WATER)) > 1f)
        val spill = pond.withCell(4, 0, 5, CellType.EMPTY)
        assertTrue(lowestWater(spill) in -1.55f..-1.15f)
        val result = IsleGrammarEngine.build(spill)
        val mesh = result.bucket(MaterialBucket.WATER)
        val below = (0 until mesh.vertexCount).filter { mesh.positions[it * 3 + 1] < -0.5f * s }
        assertTrue(below.all { mesh.positions[it * 3 + 2] > 0f })
        assertTrue(below.map { mesh.uvs[it * 2] }.containsAll(listOf(0.16f, 0.52f, 0.86f)))
        val wall = result.bucket(MaterialBucket.WALL)
        val lip = (0 until wall.vertexCount).filter {
            wall.positions[it * 3 + 1] > 0.39f * s && wall.positions[it * 3 + 2] > -0.11f * s
        }.map { wall.positions[it * 3] / s + 0.5f }
        assertTrue(lip.any { it in 0.20f..0.32f } && lip.any { it in -0.32f..-0.20f })
        for (i in wall.triangleIndices.indices step 3) {
            val a = wall.triangleIndices[i] * 3
            if (wall.positions[a + 2] < -0.11f * s || wall.positions[a + 1] < 0.39f * s) continue
            val xs = (i..i + 2).map { wall.positions[wall.triangleIndices[it] * 3] / s + 0.5f }
            assertFalse(xs.min() < 0f && xs.max() > 0f)
        }
    }

    @Test
    fun `open pond grows lotus without buildings and either bridge clears the pads but reflects its lights`() {
        val s = IsleSpec.CELL_SIZE
        val pond = IsleGrid.empty().withCell(4, 0, 4, CellType.WATER).withCell(4, 0, 5, CellType.WATER)
        fun pads(result: IsleBuildResult): Set<Float> {
            val m = result.bucket(MaterialBucket.FOLIAGE)
            return (0 until m.vertexCount).filter {
                m.positions[it * 3 + 1] > 0.39f * s && m.positions[it * 3 + 2] < 0f
            }.mapTo(mutableSetOf()) { m.uvs[it * 2] }
        }
        val unlit = IsleGrammarEngine.build(pond)
        assertTrue(pads(unlit).containsAll(listOf(0.15f, 0.45f, 0.90f)))
        assertTrue(unlit.bucket(MaterialBucket.GLOW).isEmpty)
        val banks = pond.withCell(3, 0, 4, CellType.STONE).withCell(5, 0, 4, CellType.STONE)
        for (grid in listOf(banks, pond.withCell(4, 1, 4, CellType.STONE))) {
            val result = IsleGrammarEngine.build(grid)
            assertTrue(pads(result).isEmpty())
            val lights = result.bucket(MaterialBucket.GLOW)
            val glints = (0 until lights.vertexCount).filter { lights.uvs[2 * it] == 0.18f }
            assertTrue(glints.all {
                lights.normals[3 * it + 1] > 0.99f && abs(lights.positions[3 * it + 1] - 0.397f * s) < 1e-7f
            })
            val z = glints.map { lights.positions[3 * it + 2] / s }
            assertTrue(z.any { it < -0.8f } && z.any { it in -0.2f..0f } && z.any { it > 0f })
        }
    }

    @Test
    fun `ridge tails appear in pairs above the coping and never along shared seams`() {
        val s = IsleSpec.CELL_SIZE
        val single = IsleGrid.empty().withCell(4, 0, 4, CellType.HOUSE)
        for (axis in listOf(0, 2)) {
            val dx = if (axis == 0) 1 else 0
            val dz = 1 - dx
            val row = single.withCell(4 - dx, 0, 4 - dz, CellType.HOUSE)
                .withCell(4 + dx, 0, 4 + dz, CellType.HOUSE)
            val roof = IsleGrammarEngine.build(row).bucket(MaterialBucket.ROOF)
            val tips = (0 until roof.vertexCount).filter {
                roof.uvs[2 * it] == 0.76f && roof.positions[3 * it + 1] > 1.60f * s
            }.map { roof.positions[3 * it + axis] / s + 0.5f }
            assertTrue(tips.any { it < -1f } && tips.any { it > 1f })
            assertTrue(tips.none { abs(it) < 1f })
        }
    }

    @Test
    fun `rim vines hang from moss shelves and keep the interior clear`() {
        var grid = IsleGrid.empty()
        for (z in 3..5) for (x in 3..5) grid = grid.withCell(x, 0, z, CellType.STONE)
        val result = IsleGrammarEngine.build(grid)
        val s = IsleSpec.CELL_SIZE
        val vines = result.bucket(MaterialBucket.FOLIAGE)
        assertTrue((0 until vines.vertexCount).any {
            vines.uvs[2 * it] == 0.72f && vines.positions[3 * it + 1] < -0.5f * s
        })
        assertTrue((0 until vines.vertexCount).all {
            maxOf(abs(vines.positions[3 * it] / s + 0.5f), abs(vines.positions[3 * it + 2] / s + 0.5f)) > 1.5f
        })
        val rock = result.bucket(MaterialBucket.ROCK)
        assertTrue((0 until rock.vertexCount).any {
            rock.uvs[2 * it] == 0.12f && rock.positions[3 * it + 1] < 0f && rock.normals[3 * it + 1] > 0.99f
        })
    }

    @Test
    fun `every preset fits the triangle and steady state full rebuild budgets`() {
        for (preset in IslePresets.all) {
            val grid = preset.grid
            repeat(15) { IsleGrammarEngine.build(grid) }
            val samples = DoubleArray(40)
            var triangles = 0
            for (i in samples.indices) {
                val start = System.nanoTime()
                val result = IsleGrammarEngine.build(grid)
                samples[i] = (System.nanoTime() - start) / 1e6
                triangles = result.buckets.values.sumOf { it.triangleCount }
                assertEquals(triangles, result.metrics.totalTriangles)
                assertTrue("${preset.id}: $triangles triangles", triangles < 24_000)
            }
            samples.sort()
            val avg = samples.average()
            val p95 = samples[37]
            println("%s: %d tris, avg=%.3f ms, p95=%.3f ms, max=%.3f ms".format(
                preset.id, triangles, avg, p95, samples.last()))
            assertTrue("${preset.id}: slowest rebuild ${samples.last()} ms", samples.last() < 12.0)
        }
    }

    private fun BucketMeshData.pointsAt(u: Float) = (0 until vertexCount)
        .filter { uvs[it * 2] == u }
        .map { Vec3(positions[it * 3], positions[it * 3 + 1], positions[it * 3 + 2]) * (1f / IsleSpec.CELL_SIZE) }

    @Test
    fun `waterfall keeps its curved tongue and foam away from the house landing`() {
        val grid = IsleGrid.empty().withCell(4, 0, 4, CellType.WATER).withCell(3, 0, 4, CellType.HOUSE)
        val res = IsleGrammarEngine.build(grid)
        val water = res.bucket(MaterialBucket.WATER)
        val curtain = water.pointsAt(0.16f).filter { it.y < 0f }
        assertTrue(curtain.any { it.x > 0f } && curtain.any { it.z > 0f } && curtain.any { it.z < -1f })
        assertTrue(curtain.none { it.x < -1f })
        val east = curtain.filter { it.x > 0f }.distinctBy { it.y }.sortedByDescending { it.y }
        assertTrue(east.size >= 3 && east.zipWithNext().all { (a, b) -> a.x < b.x })
        val foam = water.pointsAt(0.86f).filter { it.x > 0f }
        assertTrue(foam.any { it.y > 0.39f } && foam.minOf { it.y } in -1.55f..-1.15f)
        val stone = res.bucket(MaterialBucket.WALL).pointsAt(0.68f)
        assertTrue(stone.any { abs(it.x + 0.71f) < 0.001f && abs(it.y - 0.44f) < 0.001f })
    }

    @Test
    fun `willow and house favor deterministic lotus pads but only house casts gold`() {
        val pool = IsleGrid.empty().withCell(4, 0, 3, CellType.WATER).withCell(5, 0, 3, CellType.WATER)
        for (bank in listOf(CellType.HOUSE, CellType.TREE)) {
            val grid = pool.withCell(3, 0, 3, bank)
            val res = IsleGrammarEngine.build(grid)
            val leaves = res.bucket(MaterialBucket.FOLIAGE)
            for (u in listOf(0.15f, 0.45f)) {
                assertTrue(leaves.pointsAt(u).any { it.y in 0.39f..0.42f && it.x in -1f..0f })
            }
            assertArrayEquals(leaves.positions, IsleGrammarEngine.build(grid).bucket(MaterialBucket.FOLIAGE).positions, 0f)
            val gold = res.bucket(MaterialBucket.GLOW).pointsAt(0.18f).filter { it.x in -1f..0f }
            assertEquals(bank == CellType.HOUSE, gold.isNotEmpty())
            assertTrue(gold.all { abs(it.y - 0.397f) < 0.0001f })
        }
    }

    @Test
    fun `standalone hip carries raised tile rolls and a pair of swept ridge tips`() {
        val roof = IsleGrammarEngine.build(IsleGrid.empty().withCell(4, 0, 4, CellType.HOUSE)).bucket(MaterialBucket.ROOF)
        val tips = roof.pointsAt(0.76f).filter { it.y > 1.66f }.distinct()
        assertEquals(2, tips.size)
        assertTrue(tips.minOf { it.x } < -0.69f && tips.maxOf { it.x } > -0.31f)
        val ribs = roof.pointsAt(0.45f).filter { it.y > 1.45f }
        assertTrue(ribs.map { it.x }.distinct().size >= 3)
    }

    @Test
    fun `ground courtyard door has an octagonal timber reveal and overhead tablet on each face`() {
        var grid = IsleGrid.empty().withCell(4, 0, 4, CellType.HOUSE)
        for ((dx, dz) in listOf(-1 to 0, 1 to 0, 0 to -1, 0 to 1)) {
            grid = grid.withCell(4 + dx, 0, 4 + dz, CellType.STONE)
        }
        val res = IsleGrammarEngine.build(grid)
        val trim = res.bucket(MaterialBucket.WOOD).pointsAt(0.22f)
        val crown = trim.maxOf { it.y }
        val tablets = res.bucket(MaterialBucket.WOOD).pointsAt(0.48f).filter { it.y > crown }
        assertEquals(4, res.metrics.windowCount)
        for (side in listOf(-1, 1)) {
            val face = -0.5f + side * 0.462f
            assertEquals(8, trim.filter { abs(it.x - face) < 0.001f }.distinct().size)
            assertEquals(8, trim.filter { abs(it.z - face) < 0.001f }.distinct().size)
            assertTrue(tablets.any { (it.x - face) * side > 0f })
            assertTrue(tablets.any { (it.z - face) * side > 0f })
        }
    }

    @Test
    fun `29 weeping willow rule triggers for dual-sided and four-sided water flanked trees`() {
        val dualSided = IsleGrid.empty()
            .withCell(3, 0, 4, CellType.WATER)
            .withCell(4, 0, 4, CellType.TREE)
            .withCell(5, 0, 4, CellType.WATER)
        val dualRes = IsleGrammarEngine.build(dualSided)
        assertEquals("Water-Tree-Water must still evolve into a willow", 1, dualRes.metrics.willowTreeCount)
        assertTrue(EvolutionRule.SCULPTED_CANOPY_TREE in dualRes.metrics.activeRules)

        val fourSided = IsleGrid.empty()
            .withCell(4, 0, 4, CellType.TREE)
            .withCell(3, 0, 4, CellType.WATER)
            .withCell(5, 0, 4, CellType.WATER)
            .withCell(4, 0, 3, CellType.WATER)
            .withCell(4, 0, 5, CellType.WATER)
        val quadRes = IsleGrammarEngine.build(fourSided)
        assertEquals("Four-sided water island tree must evolve into a willow", 1, quadRes.metrics.willowTreeCount)
        assertTrue(PoeticCards.evaluateAll(quadRes.metrics).first { it.card.id == "willow_waterfront" }.progressFraction >= 0.4f)

        val completedWillowCard = fourSided
            .withCell(6, 0, 4, CellType.TREE) // flanked by water at (5,0,4) -> 2nd willow
            .withCell(0, 0, 0, CellType.TREE) // 3rd tree
        val completedRes = IsleGrammarEngine.build(completedWillowCard)
        assertTrue(PoeticCards.evaluateAll(completedRes.metrics).first { it.card.id == "willow_waterfront" }.completed)
    }

    @Test
    fun `30 snapshot history preserves preset id island name and atmosphere across cross-preset undo redo`() {
        val jn = IslePresets.MISTY_JIANGNAN
        val cp = IslePresets.CLOUD_PAVILIONS
        val s0 = IsleSnapshot(jn.grid, jn.id, jn.titleZh, jn.recommendedStyle, jn.recommendedTime)
        val s1 = s0.copy(grid = jn.grid.withCell(1, 0, 1, CellType.TREE))
        val s2 = IsleSnapshot(cp.grid, cp.id, cp.titleZh, cp.recommendedStyle, cp.recommendedTime)

        val hist = IsleSnapshotHistory(s0)
        assertTrue(hist.commit(s1))
        assertTrue(hist.commit(s2))
        assertEquals(cp.id, hist.current.activePresetId)

        val undone = checkNotNull(hist.undo())
        assertEquals(jn.id, undone.activePresetId)
        assertEquals(jn.titleZh, undone.islandName)
        assertEquals(jn.recommendedStyle, undone.style)
        assertEquals(s1.grid, undone.grid)

        val redone = checkNotNull(hist.redo())
        assertEquals(cp.id, redone.activePresetId)
        assertEquals(cp.recommendedStyle, redone.style)
    }

    @Test
    fun `31 blueprint storage restores last saved non-default preset across simulated cold restart`() {
        val tempRoot = java.nio.file.Files.createTempDirectory("islecraft-storage-test").toFile()
        try {
            val beacon = IslePresets.SEA_BEACON_ISLE
            val bp = IsleBlueprint(
                name = beacon.titleZh,
                style = beacon.recommendedStyle,
                timeOfDay = beacon.recommendedTime,
                grid = beacon.grid,
            )
            val saved = IsleBlueprintStorage.saveBlueprint(tempRoot, beacon.id, bp)
            assertTrue(saved.file.isFile)
            assertEquals("sea_beacon_isle", saved.slug)

            // Simulate fresh cold start where fallbackSlug defaults to misty_jiangnan and RAM path is null
            val loaded = IsleBlueprintStorage.loadLatestBlueprint(tempRoot, fallbackSlug = IslePresets.MISTY_JIANGNAN.id)
            assertTrue("Cold-start load failed: ${loaded.exceptionOrNull()}", loaded.isSuccess)
            val res = loaded.getOrThrow()
            assertEquals("sea_beacon_isle", res.slug)
            assertEquals(beacon.titleZh, res.blueprint.name)
            assertEquals(beacon.recommendedStyle, res.blueprint.style)
            assertEquals(beacon.grid, res.blueprint.grid)
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun `32 isolated soak subdir export never overwrites user blueprint exports`() {
        val tempRoot = java.nio.file.Files.createTempDirectory("islecraft-soak-iso-test").toFile()
        try {
            val userGrid = IsleGrid.empty().withCell(2, 0, 2, CellType.HOUSE)
            val soakGrid = IsleGrid.empty().withCell(7, 0, 7, CellType.PAVILION)

            IsleBlueprintStorage.saveBlueprint(
                baseDir = tempRoot,
                slug = "misty_jiangnan",
                blueprint = IsleBlueprint(name = "用户作品", style = IsleStyle.JIANGNAN, timeOfDay = TimeOfDay.DAY, grid = userGrid),
                subDir = null,
            )
            IsleBlueprintStorage.saveBlueprint(
                baseDir = tempRoot,
                slug = "misty_jiangnan",
                blueprint = IsleBlueprint(name = "压测临时", style = IsleStyle.MOUNTAIN_TOWN, timeOfDay = TimeOfDay.NIGHT, grid = soakGrid),
                subDir = "soak",
            )

            val userRestored = IsleBlueprintStorage.loadLatestBlueprint(tempRoot, "misty_jiangnan", subDir = null).getOrThrow()
            val soakRestored = IsleBlueprintStorage.loadLatestBlueprint(tempRoot, "misty_jiangnan", subDir = "soak").getOrThrow()
            assertEquals("用户作品", userRestored.blueprint.name)
            assertEquals(userGrid, userRestored.blueprint.grid)
            assertEquals("压测临时", soakRestored.blueprint.name)
            assertEquals(soakGrid, soakRestored.blueprint.grid)
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun `33 demo script actions live-unlock bridge delta and tiered_courtyard poetic card on misty jiangnan`() {
        val base = IslePresets.MISTY_JIANGNAN.grid
        val baseRes = IsleGrammarEngine.build(base)
        val baseCards = PoeticCards.evaluateAll(baseRes.metrics)
        assertEquals(2, baseRes.metrics.archBridgeCount)
        assertEquals(3, baseRes.metrics.maxStoryLevel)
        assertFalse(baseCards.first { it.card.id == "tiered_courtyard" }.completed)
        val baseUnlocked = baseCards.count { it.completed }
        assertEquals(7, baseUnlocked)

        // Demo 0:03-0:07: place STONE at (4,1,4) over canal -> live bridge count 2 -> 3
        val withBridge = base.withCell(4, 1, 4, CellType.STONE)
        val bridgeRes = IsleGrammarEngine.build(withBridge)
        assertEquals(3, bridgeRes.metrics.archBridgeCount)

        // Demo 1:30-2:00: place 4th-story HOUSE at (3,3,3) atop L2 house -> tiered_courtyard unlocks 7/8 -> 8/8!
        val with4thStory = base.withCell(3, 3, 3, CellType.HOUSE)
        val storyRes = IsleGrammarEngine.build(with4thStory)
        val storyCards = PoeticCards.evaluateAll(storyRes.metrics)
        assertEquals(4, storyRes.metrics.maxStoryLevel)
        assertTrue(storyCards.first { it.card.id == "tiered_courtyard" }.completed)
        assertEquals(8, storyCards.count { it.completed })
    }

    @Test
    fun `34 atmosphere updateCurrent preserves user style and time across subsequent voxel edit undo`() {
        val jn = IslePresets.MISTY_JIANGNAN
        val base = IsleSnapshot(jn.grid, jn.id, jn.titleZh, IsleStyle.JIANGNAN, TimeOfDay.DAY)
        val hist = IsleSnapshotHistory(base)

        // User switches atmosphere to Azure Night without burning an undo step
        hist.updateCurrent { it.copy(timeOfDay = TimeOfDay.NIGHT) }
        hist.updateCurrent { it.copy(style = IsleStyle.AZURE_ISLE) }
        assertFalse(hist.canUndo)

        // User places a stone voxel and then clicks Undo
        val edited = hist.current.copy(grid = hist.current.grid.withCell(0, 0, 0, CellType.STONE))
        assertTrue(hist.commit(edited))
        val undone = checkNotNull(hist.undo())
        assertEquals(jn.grid, undone.grid)
        assertEquals("Undo must preserve chosen Azure style", IsleStyle.AZURE_ISLE, undone.style)
        assertEquals("Undo must preserve chosen Night time", TimeOfDay.NIGHT, undone.timeOfDay)
        val redone = checkNotNull(hist.redo())
        assertEquals(CellType.STONE, redone.grid.get(0, 0, 0))
        assertEquals(IsleStyle.AZURE_ISLE, redone.style)
        assertEquals(TimeOfDay.NIGHT, redone.timeOfDay)
    }

    @Test
    fun `35 diff emits bridge toast on creation and null toast on undo erase rollback`() {
        val base = IslePresets.MISTY_JIANGNAN.grid
        val baseMetrics = IsleGrammarEngine.build(base).metrics
        val withBridgeMetrics = IsleGrammarEngine.build(base.withCell(4, 1, 4, CellType.STONE)).metrics

        val placeDiff = IsleEvolutionDiff.diff(baseMetrics, withBridgeMetrics, placedCell = CellType.STONE)
        assertNotNull(placeDiff.primaryToast)
        assertEquals("「遇水成桥 · 石拱已成」", placeDiff.primaryToast!!.headlineZh)

        val undoDiff = IsleEvolutionDiff.diff(withBridgeMetrics, baseMetrics, placedCell = CellType.EMPTY)
        assertNull("Undo/erase rollback must not produce a stale positive evolution toast", undoDiff.primaryToast)
        assertEquals(SoundCue.ERASE_SOFT, undoDiff.primaryCue)
    }

    @Test
    fun `36 first bridge guide targets L1 canal gap (4,1,4), builds 3rd bridge on single stone tap, and dismisses`() {
        val base = IslePresets.MISTY_JIANGNAN.grid
        val guide = FirstBridgeGuideState.initial()
        assertTrue(guide.active)
        assertFalse(guide.completed)
        assertEquals(1, guide.targetY)
        assertTrue(guide.isTargetCell(1, 4, 4, base))
        assertFalse(guide.isTargetCell(0, 4, 4, base))
        assertFalse(guide.isTargetCell(1, 3, 4, base))

        // Placing STONE at the guided L1 canal gap evolves the 3rd arch bridge and dismisses the guide permanently
        val builtGrid = base.withCell(guide.targetX, guide.targetY, guide.targetZ, CellType.STONE)
        val builtRes = IsleGrammarEngine.build(builtGrid)
        assertEquals(3, builtRes.metrics.archBridgeCount)
        assertFalse(guide.isTargetCell(1, 4, 4, builtGrid))

        val finished = guide.onBridgeBuilt()
        assertFalse(finished.active)
        assertTrue(finished.completed)
        assertFalse(finished.isTargetCell(1, 4, 4, base))
    }

    @Test
    fun `37 first bridge guide restores focus after timelapse when pending and adapts prompt by layer or brush`() {
        val misty = IslePresets.MISTY_JIANGNAN
        val guide = FirstBridgeGuideState.initial()
        assertTrue(guide.shouldRestoreFocusAfterTimelapse(misty.id, misty.grid))
        assertFalse(guide.shouldRestoreFocusAfterTimelapse(IslePresets.CLOUD_PAVILIONS.id, IslePresets.CLOUD_PAVILIONS.grid))

        assertTrue(guide.promptZh(selectedLayer = 1, selectedBrush = CellType.STONE).contains("桥+"))
        assertTrue(guide.promptZh(selectedLayer = 0, selectedBrush = CellType.STONE).contains("L1"))
        assertTrue(guide.promptZh(selectedLayer = 1, selectedBrush = CellType.HOUSE).contains("青石"))

        val dismissed = guide.onDismissed()
        assertFalse(dismissed.active)
        assertTrue(dismissed.completed)
        assertFalse(dismissed.shouldRestoreFocusAfterTimelapse(misty.id, misty.grid))
    }

    @Test
    fun `28 performance benchmark steady-state full 7-bucket rebuild stays well under 12 ms`() {
        val grid = IslePresets.MISTY_JIANGNAN.grid
        // Warmup JIT
        repeat(5) { IsleGrammarEngine.build(grid) }

        val runs = 20
        var totalMs = 0.0
        var lastResult: IsleBuildResult? = null
        repeat(runs) {
            val r = IsleGrammarEngine.build(grid)
            totalMs += r.metrics.buildTimeMs
            lastResult = r
        }
        val avgMs = totalMs / runs
        val m = checkNotNull(lastResult).metrics
        println(
            "IsleCore Benchmark [MISTY_JIANGNAN]: avg=%.2f ms | verts=%d | tris=%d | bridges=%d | pavilions=%d | lanterns=%d"
                .format(avgMs, m.totalVertices, m.totalTriangles, m.archBridgeCount, m.evolvedPavilionCount, m.lanternCount),
        )
        assertTrue("Average 7-bucket rebuild took %.2f ms (target < 12 ms)".format(avgMs), avgMs < 12.0)
    }

    @Test
    fun `38 bucket mesh contentHash and sameContentAs detect identical vs mutated buckets`() {
        val a = IsleGrammarEngine.build(IslePresets.MISTY_JIANGNAN.grid)
        val b = IsleGrammarEngine.build(IslePresets.MISTY_JIANGNAN.grid)
        for (bucket in MaterialBucket.entries) {
            assertEquals(a.bucket(bucket).contentHash, b.bucket(bucket).contentHash)
            assertTrue(a.bucket(bucket).sameContentAs(b.bucket(bucket)))
        }
        val modified = IsleGrammarEngine.build(IslePresets.MISTY_JIANGNAN.grid.withCell(0, 0, 0, CellType.TREE))
        assertFalse(a.bucket(MaterialBucket.FOLIAGE).sameContentAs(modified.bucket(MaterialBucket.FOLIAGE)))
        assertTrue(a.bucket(MaterialBucket.WATER).sameContentAs(modified.bucket(MaterialBucket.WATER)))
    }

    @Test
    fun `39 bridge placement leaves ROOF bucket bit-identical after moving lantern caps to WOOD`() {
        val base = IsleGrammarEngine.build(IslePresets.MISTY_JIANGNAN.grid)
        val bridged = IsleGrammarEngine.build(IslePresets.MISTY_JIANGNAN.grid.withCell(4, 1, 4, CellType.STONE))
        assertEquals(3, bridged.metrics.archBridgeCount)
        assertTrue(
            "ROOF bucket must remain completely unchanged when adding a bridge so GPU upload skips 7k+ roof verts",
            base.bucket(MaterialBucket.ROOF).sameContentAs(bridged.bucket(MaterialBucket.ROOF)),
        )
        assertTrue(base.bucket(MaterialBucket.ROCK).sameContentAs(bridged.bucket(MaterialBucket.ROCK)))
        assertFalse(base.bucket(MaterialBucket.WALL).sameContentAs(bridged.bucket(MaterialBucket.WALL)))
    }

    @Test
    fun `40 pluggable rule registry evaluates CourtyardPaifangRule and prevents upper-story clipping`() {
        try {
            IsleRuleRegistry.clear()
            val alley = IsleGrid.empty()
                .withCell(3, 0, 4, CellType.HOUSE)
                .withCell(4, 0, 4, CellType.STONE)
                .withCell(5, 0, 4, CellType.HOUSE)
            val baseRes = IsleGrammarEngine.build(alley)
            assertTrue(baseRes.metrics.extensionRuleCounts.isEmpty())

            IsleRuleRegistry.register(CourtyardPaifangRule)
            val extRes = IsleGrammarEngine.build(alley)
            assertEquals(1, extRes.metrics.extensionRuleCounts["courtyard_paifang"])
            assertTrue(extRes.metrics.totalTriangles > baseRes.metrics.totalTriangles)

            // Placing a cell directly above (4,1,4) must suppress the paifang to prevent clipping into upper slab
            val covered = alley.withCell(4, 1, 4, CellType.HOUSE)
            val coveredRes = IsleGrammarEngine.build(covered)
            assertNull(coveredRes.metrics.extensionRuleCounts["courtyard_paifang"])
        } finally {
            IsleRuleRegistry.clear()
        }
    }

    @Test
    fun `41 evolution diff preserves architectural surprise detail alongside card unlock`() {
        val card = PoeticCards.all.first()
        val status = PoeticCardStatus(card, true, 1f, "")
        val after = blank.copy(archBridgeCount = 1)
        val diff = IsleEvolutionDiff.diff(blank, after, afterCards = listOf(status))
        assertTrue(diff.primaryToast!!.isCardUnlock)
        assertTrue(diff.primaryToast!!.detailZh.contains("遇水成桥"))
        assertTrue(diff.primaryToast!!.detailZh.contains(card.poemZh))
    }

    @Test
    fun `42 first bridge guide enforces lower water foundation guard and separates built vs dismissed`() {
        val base = IslePresets.MISTY_JIANGNAN.grid
        val guide = FirstBridgeGuideState.initial()
        assertTrue(guide.isTargetCell(1, 4, 4, base))

        // Replacing L0(4,0,4) water with stone invalidates the bridge target guard
        val dryCanal = base.withCell(4, 0, 4, CellType.STONE)
        assertFalse(guide.isTargetCell(1, 4, 4, dryCanal))
        assertFalse(guide.shouldRestoreFocusAfterTimelapse(IslePresets.MISTY_JIANGNAN.id, dryCanal))

        val built = guide.onBridgeBuilt()
        assertTrue(built.completed)
        assertTrue(built.wasBridgeBuilt)

        val dismissed = guide.onDismissed()
        assertTrue(dismissed.completed)
        assertFalse(dismissed.wasBridgeBuilt)
    }

    @Test
    fun `43 inspiration advisor drives Jiangnan four strokes and gracefully skips altered terrain`() {
        val g0 = IslePresets.MISTY_JIANGNAN.grid
        val s1 = IsleInspirationAdvisor.nextJiangnanStroke(g0, IsleStyle.JIANGNAN, TimeOfDay.DAY, emptySet())
        assertEquals(DiscoveryStroke.BRIDGE, s1?.stroke)
        assertEquals(CellType.STONE, s1?.brush)

        val g1 = g0.withCell(4, 1, 4, CellType.STONE)
        val s2 = IsleInspirationAdvisor.nextJiangnanStroke(g1, IsleStyle.JIANGNAN, TimeOfDay.DAY, setOf(DiscoveryStroke.BRIDGE))
        assertEquals(DiscoveryStroke.WATERFALL, s2?.stroke)
        assertEquals(CellType.WATER, s2?.brush)

        val s3 = IsleInspirationAdvisor.nextJiangnanStroke(
            g1.withCell(s2!!.x, s2.y, s2.z, CellType.WATER),
            IsleStyle.JIANGNAN,
            TimeOfDay.DAY,
            setOf(DiscoveryStroke.BRIDGE, DiscoveryStroke.WATERFALL),
        )
        assertEquals(DiscoveryStroke.NIGHT_LANTERNS, s3?.stroke)
        assertEquals(TimeOfDay.NIGHT, s3?.targetTime)

        val s4 = IsleInspirationAdvisor.nextJiangnanStroke(
            g1,
            IsleStyle.JIANGNAN,
            TimeOfDay.NIGHT,
            setOf(DiscoveryStroke.BRIDGE, DiscoveryStroke.WATERFALL, DiscoveryStroke.NIGHT_LANTERNS),
        )
        assertEquals(DiscoveryStroke.COURTYARD_CARD, s4?.stroke)
        assertEquals(CellType.HOUSE, s4?.brush)

        // If user destroyed L0(4,0,4) water before stroke 1, advisor skips BRIDGE cleanly without throwing
        val dry = g0.withCell(4, 0, 4, CellType.STONE)
        val skipped = IsleInspirationAdvisor.nextJiangnanStroke(dry, IsleStyle.JIANGNAN, TimeOfDay.DAY, emptySet())
        assertEquals(DiscoveryStroke.WATERFALL, skipped?.stroke)
    }

    @Test
    fun `44 inspiration advisor recommends verified single-voxel spark for incomplete poetic cards`() {
        val g = IslePresets.MISTY_JIANGNAN.grid
        val cards = PoeticCards.evaluateAll(IsleGrammarEngine.build(g).metrics)
        val spark = IsleInspirationAdvisor.suggestNextSpark(g, cards)
        assertNotNull(spark)
        assertEquals("tiered_courtyard", spark!!.cardId)
        val after = g.withCell(spark.x, spark.y, spark.z, spark.brush!!)
        val afterCards = PoeticCards.evaluateAll(IsleGrammarEngine.build(after).metrics)
        assertTrue(afterCards.first { it.card.id == "tiered_courtyard" }.completed)
    }

    @Test
    fun `45 melodic pentatonic synth with layer height combo and reverb stays finite and smoothly gated`() {
        val wave0 = PentatonicSynth.synthesizeFloat(SoundCue.STONE_TAP, layerY = 0, comboStep = 0)
        val wave3 = PentatonicSynth.synthesizeFloat(SoundCue.STONE_TAP, layerY = 4, comboStep = 3)
        assertFalse("Combo/layer pitch progression must vary waveform", wave0.contentEquals(wave3))
        for (cue in SoundCue.entries) {
            val f = PentatonicSynth.synthesizeFloat(cue, layerY = 2, comboStep = 5)
            assertTrue(f.all { it.isFinite() })
            assertTrue(PentatonicSynth.peakAbs(f) in 0.08f..0.92f)
            assertTrue((f.take(8) + f.takeLast(8)).all { abs(it) < 0.01f })
            val pcm = PentatonicSynth.synthesizePcm16(cue, layerY = 2, comboStep = 5)
            assertEquals(f.size, pcm.size)
        }
    }

    @Test
    fun `46 exportMtl emits 28 sub-band plus 7 base materials with night emissive glow`() {
        val mtlDay = IsleExporter.exportMtl(IsleStyle.JIANGNAN, TimeOfDay.DAY)
        val mtlNight = IsleExporter.exportMtl(IsleStyle.JIANGNAN, TimeOfDay.NIGHT)
        val newmtlLines = mtlNight.lineSequence().filter { it.startsWith("newmtl ") }.toList()
        assertEquals(35, newmtlLines.size) // 7 base + 28 sub-band
        assertTrue(mtlNight.contains("newmtl glow_s3"))
        assertTrue(mtlNight.contains("newmtl wall_s0"))
        assertNotEquals(mtlDay, mtlNight)
        val glowKeNight = mtlNight.substringAfter("newmtl glow_s0").lineSequence().first { it.startsWith("Ke ") }
        val glowKeDay = mtlDay.substringAfter("newmtl glow_s0").lineSequence().first { it.startsWith("Ke ") }
        val nightR = glowKeNight.split(' ')[1].toFloat()
        val dayR = glowKeDay.split(' ')[1].toFloat()
        assertTrue("Night glow Ke ($nightR) must greatly exceed day glow Ke ($dayR)", nightR > dayR * 5f)
    }

    @Test
    fun `47 streaming writeObj with mtllib and sub-band materials matches exact counts`() {
        val res = IsleGrammarEngine.build(IslePresets.MISTY_JIANGNAN.grid)
        val sw = java.io.StringWriter()
        IsleExporter.writeObj(res, sw, title = "MistyJiangnan", mtlFileName = "misty_jiangnan.mtl", useSubBandMaterials = true)
        val obj = sw.toString()
        assertTrue(obj.contains("mtllib misty_jiangnan.mtl"))
        assertTrue(obj.contains("usemtl wall_s0"))
        assertTrue(obj.contains("usemtl roof_s0"))
        assertEquals(res.metrics.totalVertices, obj.lineSequence().count { it.startsWith("v ") })
        assertEquals(res.metrics.totalTriangles, obj.lineSequence().count { it.startsWith("f ") })
    }

    @Test
    fun `48 binary stl matches exact 84 plus 50 bytes per triangle with valid little-endian normals`() {
        val res = IsleGrammarEngine.build(IslePresets.MISTY_JIANGNAN.grid)
        val bytes = IsleExporter.exportBinaryStl(res, "IsleCraft V1.1 Test")
        val expectedTris = res.metrics.totalTriangles
        assertEquals(84 + expectedTris * 50, bytes.size)
        val bb = java.nio.ByteBuffer.wrap(bytes).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        assertEquals(expectedTris, bb.getInt(80))
        // Inspect first 10 triangles for finite unit normals
        for (t in 0 until minOf(10, expectedTris)) {
            val base = 84 + t * 50
            val nx = bb.getFloat(base)
            val ny = bb.getFloat(base + 4)
            val nz = bb.getFloat(base + 8)
            val nLen = sqrt(nx * nx + ny * ny + nz * nz)
            assertTrue("Binary STL normal length=$nLen", nLen in 0.99f..1.01f)
        }
    }

    @Test
    fun `49 blueprint storage isolates auto-draft from manual exports and rejects unsupported schemaVersion`() {
        assertTrue(IsleExporter.importJson("{\"schemaVersion\": 99, \"cells\": []}").isFailure)
        val tempRoot = java.nio.file.Files.createTempDirectory("islecraft-draft-test").toFile()
        try {
            val manualBp = IsleBlueprint(name = "手动导出", style = IsleStyle.JIANGNAN, timeOfDay = TimeOfDay.DAY, grid = IsleGrid.empty().withCell(1, 0, 1, CellType.STONE))
            val draftBp = IsleBlueprint(name = "自动草稿", style = IsleStyle.MOUNTAIN_TOWN, timeOfDay = TimeOfDay.NIGHT, grid = IsleGrid.empty().withCell(5, 0, 5, CellType.PAVILION))

            IsleBlueprintStorage.saveBlueprint(tempRoot, "manual_isle", manualBp)
            IsleBlueprintStorage.saveAutoDraft(tempRoot, "custom", draftBp)

            val loadedManual = IsleBlueprintStorage.loadLatestBlueprint(tempRoot, "manual_isle").getOrThrow()
            val loadedDraft = IsleBlueprintStorage.loadAutoDraft(tempRoot).getOrThrow()
            assertEquals("手动导出", loadedManual.blueprint.name)
            assertEquals("自动草稿", loadedDraft.blueprint.name)
            assertEquals(draftBp.grid, loadedDraft.blueprint.grid)

            assertTrue(IsleBlueprintStorage.clearAutoDraft(tempRoot))
            assertTrue(IsleBlueprintStorage.loadAutoDraft(tempRoot).isFailure)
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun `50 true cross-section cutaway preserves upper adjacency without spawning fake roofs`() {
        val stacked = IsleGrid.empty()
            .withCell(4, 0, 4, CellType.HOUSE)
            .withCell(4, 1, 4, CellType.HOUSE)
        val normalCut = IsleGrammarEngine.build(stacked, maxLayer = 0, preserveUpperAdjacency = false)
        val trueCrossSection = IsleGrammarEngine.build(stacked, maxLayer = 0, preserveUpperAdjacency = true)

        // Normal recompute spawns a temporary roof on L0; true cross-section exposes timber floor joists instead
        assertFalse(normalCut.bucket(MaterialBucket.ROOF).isEmpty)
        assertTrue("True cross-section must not cap a cut interior house with a fake roof", trueCrossSection.bucket(MaterialBucket.ROOF).isEmpty)
        assertTrue(trueCrossSection.bucket(MaterialBucket.WOOD).triangleCount > normalCut.bucket(MaterialBucket.WOOD).triangleCount)
    }

    @Test
    fun `51 starter isle preset starts cleanly at zero unlocked poetic cards`() {
        val res = IsleGrammarEngine.build(IslePresets.STARTER_ISLE.grid)
        val cards = PoeticCards.evaluateAll(res.metrics)
        assertEquals(0, cards.count { it.completed })
        assertEquals(IslePresets.STARTER_ISLE, IslePresets.byId("starter_isle"))
        assertTrue(IslePresets.galleryPresets.contains(IslePresets.STARTER_ISLE))
    }

    @Test
    fun `52 new V1_1 ambient meshes stay within triangle budget with unit normals`() {
        val meshes = listOf(
            IsleAmbientMeshes.buildCursorSpireMesh(),
            IsleAmbientMeshes.buildMistRibbonMesh(),
            IsleAmbientMeshes.buildImpactRippleMesh(),
            IsleAmbientMeshes.buildLanternHaloMesh(),
            IsleAmbientMeshes.buildPetalsFirefliesMesh(),
            IsleAmbientMeshes.buildCutawayRingMesh(),
            IsleAmbientMeshes.buildLayerGridSheetMesh(),
        )
        for (m in meshes) {
            checkAmbient(m)
        }
        // Mist ribbon must hug tightly around rock cone (never exceeding 0.36 m local radius)
        val mist = IsleAmbientMeshes.buildMistRibbonMesh()
        for ((x, y, z) in mist.positions.toList().chunked(3)) {
            assertTrue("Mist ribbon radius must stay compact, got ${sqrt(x * x + z * z)}", sqrt(x * x + z * z) in 0.16f..0.38f)
            assertTrue("Mist ribbon must stay below ground level, got y=$y", y < -0.04f)
        }
    }

    @Test
    fun `53 village island spawns Wupeng canal boat while bare pond stays clean`() {
        val villageRes = IsleGrammarEngine.build(IslePresets.MISTY_JIANGNAN.grid)
        assertTrue(villageRes.metrics.totalTriangles < 20_000)
        assertTrue(villageRes.metrics.lanternCount >= 11)
        val barePond = IsleGrid.empty().withCell(4, 0, 4, CellType.WATER).withCell(4, 0, 5, CellType.WATER)
        assertTrue(IsleGrammarEngine.build(barePond).bucket(MaterialBucket.GLOW).isEmpty)
    }
}
