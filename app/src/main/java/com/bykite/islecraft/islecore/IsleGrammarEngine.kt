package com.bykite.islecraft.islecore

import kotlin.math.*

/**
 * Deterministic 10x10x6 tile-adjacency procedural architecture grammar.
 * Evaluates 12 Oriental floating-island evolution rules and emits 7 batched material buckets.
 */
object IsleGrammarEngine {

    private data class BridgeSpec(val alongX: Boolean, val elevated: Boolean)

    private val edges = arrayOf(Triple(-1, 0, "W"), Triple(1, 0, "E"), Triple(0, -1, "N"), Triple(0, 1, "S"))

    // Local right and outward distances in cells, with world-space height.
    private fun edgePoint(cx: Float, cz: Float, dx: Int, dz: Int, right: Float, y: Float, out: Float) =
        Vec3(cx + (dz * right + dx * out) * IsleSpec.CELL_SIZE, y, cz + (dz * out - dx * right) * IsleSpec.CELL_SIZE)

    private fun hash01(x: Int, y: Int, z: Int, salt: Int = 0): Float {
        var h = x * 374761393 + y * 668265263 + z * 2147483647 + salt * 1274126177
        h = (h xor (h ushr 13)) * 1274126177
        h = h xor (h ushr 16)
        return ((h and 0x7FFFFFFF) % 10000) / 10000f
    }

    private fun isWalkableOrBuilding(t: CellType): Boolean =
        t == CellType.STONE || t == CellType.HOUSE || t == CellType.PAVILION

    private fun isSolidStructure(t: CellType): Boolean =
        t == CellType.STONE || t == CellType.HOUSE || t == CellType.PAVILION

    fun build(
        grid: IsleGrid,
        maxLayer: Int = IsleSpec.GRID_H - 1,
        preserveUpperAdjacency: Boolean = false,
        extensions: List<IsleRuleExtension> = IsleRuleRegistry.all(),
    ): IsleBuildResult = evaluate(
        grid = grid.upToLayer(maxLayer),
        fullGrid = if (preserveUpperAdjacency && maxLayer < grid.height - 1) grid else null,
        maxCutLayer = if (preserveUpperAdjacency && maxLayer < grid.height - 1) maxLayer else -1,
        extensions = extensions,
    )

    private fun evaluate(
        grid: IsleGrid,
        fullGrid: IsleGrid? = null,
        maxCutLayer: Int = -1,
        extensions: List<IsleRuleExtension> = emptyList(),
    ): IsleBuildResult {
        val t0 = System.nanoTime()
        val builders = MaterialBucket.entries.associateWith { BucketMeshBuilder(it) }
        val rock = builders.getValue(MaterialBucket.ROCK)
        val water = builders.getValue(MaterialBucket.WATER)
        val wall = builders.getValue(MaterialBucket.WALL)
        val roof = builders.getValue(MaterialBucket.ROOF)
        val wood = builders.getValue(MaterialBucket.WOOD)
        val foliage = builders.getValue(MaterialBucket.FOLIAGE)
        val glow = builders.getValue(MaterialBucket.GLOW)

        val hasVillage = grid.countOf(CellType.HOUSE) >= 3
        var boatSpawned = false

        var waterfallCount = 0
        var embankmentCount = 0
        var multiStoryCorridorCount = 0
        var stonePlazaRailCount = 0
        val s = IsleSpec.CELL_SIZE
        val hs = s * 0.5f

        var totalOccupied = 0
        var stoneCount = 0
        var waterCount = 0
        var houseCount = 0
        var pavilionCount = 0
        var treeCount = 0

        var archBridgeCount = 0
        var evolvedPavilionCount = 0
        var connectedRoofCount = 0
        var horseHeadGableCount = 0
        var waterStiltCount = 0
        var windowCount = 0
        var lanternCount = 0
        var willowTreeCount = 0
        var floatingRockCount = 0
        var waterfrontHouseCount = 0
        var highPavilionCount = 0
        var maxStoryLevel = 0

        // Precompute inward distance from outer island boundary at y == 0 (for tapered floating rock cones)
        val inwardDepth = Array(IsleSpec.GRID_D) { IntArray(IsleSpec.GRID_W) }
        computeInwardDepth(grid, inwardDepth)

        // Precompute which cells become bridges (so adjacent auto-bridges space out gracefully)
        val autoBridgeMap = HashMap<Int, BridgeSpec>()
        detectBridges(grid, autoBridgeMap)

        // Precompute elevated cliff pavilions (isolated STONE at y >= 1)
        val cliffPavilionSet = HashSet<Int>()
        for (y in 1 until grid.height) {
            for (z in 0 until grid.depth) {
                for (x in 0 until grid.width) {
                    if (grid.get(x, y, z) == CellType.STONE &&
                        grid.get(x, y + 1, z) == CellType.EMPTY &&
                        grid.get(x, y - 1, z) != CellType.WATER
                    ) {
                        val horizNeighbors = countHorizSolid(grid, x, y, z)
                        if (horizNeighbors <= 1) {
                            cliffPavilionSet.add(cellKey(x, y, z))
                        }
                    }
                }
            }
        }

        // Evaluate all cells
        for (y in 0 until grid.height) {
            for (z in 0 until grid.depth) {
                for (x in 0 until grid.width) {
                    val cell = grid.get(x, y, z)
                    if (cell == CellType.EMPTY) continue

                    totalOccupied++
                    if (y + 1 > maxStoryLevel) maxStoryLevel = y + 1
                    when (cell) {
                        CellType.STONE -> stoneCount++
                        CellType.WATER -> waterCount++
                        CellType.HOUSE -> houseCount++
                        CellType.PAVILION -> pavilionCount++
                        CellType.TREE -> treeCount++
                        CellType.EMPTY -> Unit
                    }

                    val cx = (x - 4.5f) * s
                    val cy = y * s
                    val cz = (z - 4.5f) * s
                    val key = cellKey(x, y, z)

                    // Rule 1: FLOATING_ROCK_CONE beneath every occupied ground cell (y == 0)
                    if (y == 0) {
                        emitFloatingRockCone(rock, cx, cz, s, inwardDepth[z][x], x, z)
                        if (inwardDepth[z][x] == 1) {
                            emitCliffGarden(grid, x, z, cx, cz, s, rock, foliage)
                        }
                        floatingRockCount++
                    }

                    when (cell) {
                        CellType.WATER -> {
                            val stats = emitWaterCell(
                                grid, x, y, z, cx, cy, cz, s,
                                rock, water, wall, wood, roof, foliage, glow,
                                autoBridgeMap,
                                allowBoat = hasVillage && !boatSpawned && y == 0,
                            )
                            if (stats.hadEmbankment) embankmentCount++
                            waterfallCount += stats.waterfalls
                            if (stats.spawnedBoat) {
                                boatSpawned = true
                                lanternCount++
                            }

                            // Rule 3 (Trigger B): Automatic arch bridge across canal between two banks
                            val bridge = autoBridgeMap[key]
                            if (bridge != null && !bridge.elevated) {
                                emitArchBridge(
                                    cx, cy + 0.34f * s, cz, s,
                                    alongX = bridge.alongX,
                                    wall = wall, wood = wood, roof = roof, glow = glow,
                                )
                                archBridgeCount++
                                lanternCount += 2
                            }
                        }

                        CellType.STONE -> {
                            val elevatedBridge = autoBridgeMap[key]
                            if (elevatedBridge != null && elevatedBridge.elevated) {
                                // Rule 3 (Trigger A): STONE placed over WATER becomes high arch bridge
                                emitArchBridge(
                                    cx, cy - 0.38f * s, cz, s,
                                    alongX = elevatedBridge.alongX,
                                    wall = wall, wood = wood, roof = roof, glow = glow,
                                )
                                archBridgeCount++
                                lanternCount += 2
                            } else if (key in cliffPavilionSet) {
                                // Rule 4: CLIFF_PAVILION — isolated elevated stone terrace blooms into a scenic pavilion!
                                emitPavilion(
                                    grid, x, y, z, cx, cy, cz, s,
                                    wall = wall, roof = roof, wood = wood, glow = glow,
                                    isDoubleTier = false,
                                )
                                evolvedPavilionCount++
                                lanternCount++
                                if (y >= 2) highPavilionCount++
                            } else {
                                // Rule 11: COURTYARD_STONE_PLAZA
                                val hasRail = emitStonePlaza(grid, x, y, z, cx, cy, cz, s, wall, wood)
                                if (hasRail) stonePlazaRailCount++
                            }
                        }

                        CellType.PAVILION -> {
                            // Rule 4: Explicit PAVILION -> grand double-tier swept roof Jiangnan pavilion
                            emitPavilion(
                                grid, x, y, z, cx, cy, cz, s,
                                wall = wall, roof = roof, wood = wood, glow = glow,
                                isDoubleTier = true,
                            )
                            evolvedPavilionCount++
                            lanternCount++
                            if (y >= 2) highPavilionCount++

                            // Rule 5: WATER_PAVILION_STILTS if suspended over water or empty cliff edge
                            if (needsStilts(grid, x, y, z)) {
                                emitWaterStilts(grid, x, y, z, cx, cy, cz, s, wood)
                                waterStiltCount++
                            }
                        }

                        CellType.HOUSE -> {
                            val cutawayOpenTop = fullGrid != null && y == maxCutLayer &&
                                (fullGrid.get(x, y + 1, z) == CellType.HOUSE || fullGrid.get(x, y + 1, z) == CellType.PAVILION)
                            val houseStats = emitHouseCell(
                                grid, x, y, z, cx, cy, cz, s, hs,
                                wall = wall, roof = roof, wood = wood, glow = glow,
                                cutawayOpenTop = cutawayOpenTop,
                            )
                            if (houseStats.connectedRoof) connectedRoofCount++
                            if (houseStats.multiStoryCorridor) multiStoryCorridorCount++
                            horseHeadGableCount += houseStats.horseHeadGables
                            windowCount += houseStats.windows
                            lanternCount += houseStats.lanterns
                            if (isAdjacentTo(grid, x, y, z, CellType.WATER) ||
                                (y > 0 && grid.get(x, y - 1, z) == CellType.WATER)
                            ) {
                                waterfrontHouseCount++
                            }
                            // Rule 5: WATER_PAVILION_STILTS if overhanging water or empty air
                            if (needsStilts(grid, x, y, z)) {
                                emitWaterStilts(grid, x, y, z, cx, cy, cz, s, wood)
                                waterStiltCount++
                            }
                        }

                        CellType.TREE -> {
                            // Rule 12: SCULPTED_CANOPY_TREE (willow near water / pine on cliff / lush courtyard)
                            val isWillow = emitTreeCell(grid, x, y, z, cx, cy, cz, s, rock, wall, wood, foliage)
                            if (isWillow) willowTreeCount++
                        }

                        CellType.EMPTY -> Unit
                    }
                }
            }
        }

        // Evaluate optional pluggable architecture grammar extensions
        val extensionCounts = if (extensions.isEmpty()) {
            emptyMap()
        } else {
            val ctx = RuleEvalContext(grid = grid, cellSize = s, builders = builders)
            val map = LinkedHashMap<String, Int>(extensions.size)
            for (ext in extensions) {
                val triggered = ext.apply(ctx).coerceAtLeast(0)
                if (triggered > 0) map[ext.spec.id] = triggered
            }
            map
        }

        val bucketMeshes = builders.mapValues { it.value.build() }
        var totalVerts = 0
        var totalTris = 0
        for (m in bucketMeshes.values) {
            totalVerts += m.vertexCount
            totalTris += m.triangleCount
        }
        val elapsedMs = (System.nanoTime() - t0) / 1_000_000.0

        val ruleCounts = EvolutionRule.entries.associateWith { rule ->
            when (rule) {
                EvolutionRule.FLOATING_ROCK_CONE -> floatingRockCount
                EvolutionRule.WATER_EMBANKMENT -> embankmentCount
                EvolutionRule.WATER_ARCH_BRIDGE -> archBridgeCount
                EvolutionRule.CLIFF_PAVILION -> evolvedPavilionCount
                EvolutionRule.WATER_PAVILION_STILTS -> waterStiltCount
                EvolutionRule.CONNECTED_EAVES_ROOF -> connectedRoofCount
                EvolutionRule.HORSE_HEAD_GABLE -> horseHeadGableCount
                EvolutionRule.MULTI_STORY_CORRIDOR -> multiStoryCorridorCount
                EvolutionRule.GLOWING_LATTICE_WINDOWS -> windowCount
                EvolutionRule.EAVE_LANTERNS -> lanternCount
                EvolutionRule.COURTYARD_STONE_PLAZA -> stonePlazaRailCount
                EvolutionRule.SCULPTED_CANOPY_TREE -> treeCount
            }
        }
        val metrics = IsleMetrics(
            totalOccupied = totalOccupied,
            stoneCount = stoneCount,
            waterCount = waterCount,
            houseCount = houseCount,
            pavilionCount = pavilionCount,
            treeCount = treeCount,
            archBridgeCount = archBridgeCount,
            evolvedPavilionCount = evolvedPavilionCount,
            connectedRoofCount = connectedRoofCount,
            horseHeadGableCount = horseHeadGableCount,
            waterStiltCount = waterStiltCount,
            windowCount = windowCount,
            lanternCount = lanternCount,
            willowTreeCount = willowTreeCount,
            floatingRockCount = floatingRockCount,
            waterfrontHouseCount = waterfrontHouseCount,
            highPavilionCount = highPavilionCount,
            maxStoryLevel = maxStoryLevel,
            totalVertices = totalVerts,
            totalTriangles = totalTris,
            buildTimeMs = elapsedMs,
            activeRules = ruleCounts.filterValues { it > 0 }.keys,
            waterfallCount = waterfallCount,
            ruleCounts = ruleCounts,
            extensionRuleCounts = extensionCounts,
        )
        return IsleBuildResult(bucketMeshes, metrics)
    }

    private fun cellKey(x: Int, y: Int, z: Int): Int = (y * 16 + z) * 16 + x

    private fun countHorizSolid(grid: IsleGrid, x: Int, y: Int, z: Int): Int {
        var c = 0
        if (isSolidStructure(grid.get(x - 1, y, z))) c++
        if (isSolidStructure(grid.get(x + 1, y, z))) c++
        if (isSolidStructure(grid.get(x, y, z - 1))) c++
        if (isSolidStructure(grid.get(x, y, z + 1))) c++
        return c
    }

    private fun isAdjacentTo(grid: IsleGrid, x: Int, y: Int, z: Int, target: CellType): Boolean =
        grid.get(x - 1, y, z) == target ||
            grid.get(x + 1, y, z) == target ||
            grid.get(x, y, z - 1) == target ||
            grid.get(x, y, z + 1) == target

    private fun needsStilts(grid: IsleGrid, x: Int, y: Int, z: Int): Boolean {
        if (y <= 0) return false
        val below = grid.get(x, y - 1, z)
        return below == CellType.WATER || below == CellType.EMPTY
    }

    private fun computeInwardDepth(grid: IsleGrid, out: Array<IntArray>) {
        val w = grid.width
        val d = grid.depth
        val queue = ArrayDeque<Pair<Int, Int>>()
        for (z in 0 until d) {
            for (x in 0 until w) {
                if (grid.get(x, 0, z) == CellType.EMPTY) {
                    out[z][x] = 0
                } else {
                    val onBorder = x == 0 || x == w - 1 || z == 0 || z == d - 1 ||
                        grid.get(x - 1, 0, z) == CellType.EMPTY ||
                        grid.get(x + 1, 0, z) == CellType.EMPTY ||
                        grid.get(x, 0, z - 1) == CellType.EMPTY ||
                        grid.get(x, 0, z + 1) == CellType.EMPTY
                    if (onBorder) {
                        out[z][x] = 1
                        queue.addLast(x to z)
                    } else {
                        out[z][x] = 99
                    }
                }
            }
        }
        val dirs = arrayOf(-1 to 0, 1 to 0, 0 to -1, 0 to 1)
        while (queue.isNotEmpty()) {
            val (cx, cz) = queue.removeFirst()
            val nextDist = out[cz][cx] + 1
            for ((dx, dz) in dirs) {
                val nx = cx + dx
                val nz = cz + dz
                if (nx in 0 until w && nz in 0 until d && out[nz][nx] > nextDist) {
                    out[nz][nx] = nextDist
                    queue.addLast(nx to nz)
                }
            }
        }
    }

    private fun detectBridges(grid: IsleGrid, out: MutableMap<Int, BridgeSpec>) {
        // Trigger A: Explicit STONE above WATER -> elevated arch bridge
        for (y in 1 until grid.height) {
            for (z in 0 until grid.depth) {
                for (x in 0 until grid.width) {
                    if (grid.get(x, y, z) == CellType.STONE && grid.get(x, y - 1, z) == CellType.WATER) {
                        val xSupport = isWalkableOrBuilding(grid.get(x - 1, y - 1, z)) ||
                            isWalkableOrBuilding(grid.get(x + 1, y - 1, z)) ||
                            isWalkableOrBuilding(grid.get(x - 1, y, z)) ||
                            isWalkableOrBuilding(grid.get(x + 1, y, z))
                        val zSupport = isWalkableOrBuilding(grid.get(x, y - 1, z - 1)) ||
                            isWalkableOrBuilding(grid.get(x, y - 1, z + 1)) ||
                            isWalkableOrBuilding(grid.get(x, y, z - 1)) ||
                            isWalkableOrBuilding(grid.get(x, y, z + 1))
                        val alongX = xSupport || !zSupport
                        out[cellKey(x, y, z)] = BridgeSpec(alongX = alongX, elevated = true)
                    }
                }
            }
        }

        // Trigger B: Automatic Townscaper-style arch bridge over 1-cell canal between two banks
        for (y in 0 until grid.height) {
            for (z in 0 until grid.depth) {
                for (x in 0 until grid.width) {
                    if (grid.get(x, y, z) != CellType.WATER) continue
                    if (grid.get(x, y + 1, z) != CellType.EMPTY) continue
                    // Skip if an elevated stone bridge already arches directly over this cell
                    if (cellKey(x, y + 1, z) in out) continue

                    val wCell = grid.get(x - 1, y, z)
                    val eCell = grid.get(x + 1, y, z)
                    val nCell = grid.get(x, y, z - 1)
                    val sCell = grid.get(x, y, z + 1)

                    val xBanks = isWalkableOrBuilding(wCell) && isWalkableOrBuilding(eCell)
                    val zBanks = isWalkableOrBuilding(nCell) && isWalkableOrBuilding(sCell)

                    if (xBanks && !zBanks) {
                        // Avoid wall-to-wall bridges along straight canals: keep graceful 1-cell spacing
                        val prevBridge = out[cellKey(x, y, z - 1)]
                        val nextAlsoCanal = grid.get(x, y, z + 1) == CellType.WATER &&
                            isWalkableOrBuilding(grid.get(x - 1, y, z + 1)) &&
                            isWalkableOrBuilding(grid.get(x + 1, y, z + 1))
                        val prevWasCanal = grid.get(x, y, z - 1) == CellType.WATER &&
                            isWalkableOrBuilding(grid.get(x - 1, y, z - 1)) &&
                            isWalkableOrBuilding(grid.get(x + 1, y, z - 1))
                        val placeHere = prevBridge == null && (!prevWasCanal || !nextAlsoCanal || (z % 2 == 0))
                        if (placeHere) {
                            out[cellKey(x, y, z)] = BridgeSpec(alongX = true, elevated = false)
                        }
                    } else if (zBanks && !xBanks) {
                        val prevBridge = out[cellKey(x - 1, y, z)]
                        val nextAlsoCanal = grid.get(x + 1, y, z) == CellType.WATER &&
                            isWalkableOrBuilding(grid.get(x + 1, y, z - 1)) &&
                            isWalkableOrBuilding(grid.get(x + 1, y, z + 1))
                        val prevWasCanal = grid.get(x - 1, y, z) == CellType.WATER &&
                            isWalkableOrBuilding(grid.get(x - 1, y, z - 1)) &&
                            isWalkableOrBuilding(grid.get(x - 1, y, z + 1))
                        val placeHere = prevBridge == null && (!prevWasCanal || !nextAlsoCanal || (x % 2 == 0))
                        if (placeHere) {
                            out[cellKey(x, y, z)] = BridgeSpec(alongX = false, elevated = false)
                        }
                    }
                }
            }
        }
    }

    // =========================================================================
    // Rule 1: FLOATING_ROCK_CONE (浮岩底锥)
    // =========================================================================
    private fun emitFloatingRockCone(
        rock: BucketMeshBuilder,
        cx: Float, cz: Float, s: Float,
        depthRing: Int, x: Int, z: Int,
    ) {
        val h1 = hash01(x, 0, z, 11)
        val h2 = hash01(x, 0, z, 29)
        // Pull lower rock vertices subtly inward toward island center so cones fuse into one dramatic floating mountain mass
        val pullX = (4.5f - x) * 0.085f * s
        val pullZ = (4.5f - z) * 0.085f * s
        val jitterX = (h1 - 0.5f) * 0.10f * s
        val jitterZ = (h2 - 0.5f) * 0.10f * s

        // Upper lush mossy rock collar directly under y = 0
        val collarDepth = 0.24f * s
        rock.addFrustum(
            cx = cx, y0 = -collarDepth, cz = cz,
            hx0 = 0.49f * s, hz0 = 0.49f * s,
            y1 = 0.01f * s,
            hx1 = 0.52f * s, hz1 = 0.52f * s,
            u = 0.14f, topU = 0.12f,
            capTop = false, capBottom = false,
            sweepU = true,
        )

        // Mid cliff stratum fused organically toward center
        val midDrop = when (depthRing) {
            1 -> (0.52f + h1 * 0.26f) * s
            2 -> (1.16f + h1 * 0.36f) * s
            else -> (1.76f + h1 * 0.44f) * s
        }
        val midHalf = when (depthRing) {
            1 -> 0.30f * s
            2 -> 0.42f * s
            else -> 0.48f * s
        }
        rock.addFrustum(
            cx = cx + pullX * 0.45f, y0 = -midDrop, cz = cz + pullZ * 0.45f,
            hx0 = midHalf, hz0 = midHalf,
            y1 = -collarDepth,
            hx1 = 0.49f * s, hz1 = 0.49f * s,
            u = 0.38f,
            capTop = false, capBottom = true,
            dxTop = -pullX * 0.45f, dzTop = -pullZ * 0.45f,
            sweepU = true,
        )

        // Sculpted mountain roots & main central spire (only core + accented rim stalactites taper sharply)
        val isAccentSpire = depthRing >= 2 || h2 > 0.62f
        if (isAccentSpire) {
            val tipDrop = midDrop + when (depthRing) {
                1 -> (0.30f + h2 * 0.22f) * s
                2 -> (0.78f + h2 * 0.38f) * s
                else -> (1.28f + h2 * 0.58f) * s
            }
            val coneRadius = midHalf * 1.12f
            val tipX = cx + pullX + jitterX * 0.4f
            val tipZ = cz + pullZ + jitterZ * 0.4f
            rock.addPrism(
                cx = tipX, y0 = -tipDrop, cz = tipZ,
                r0 = 0f,
                y1 = -midDrop + 0.05f * s,
                r1 = coneRadius,
                sides = 5,
                u = if (depthRing >= 2) 0.86f else 0.64f,
                capTop = false, capBottom = false,
                angleOffset = h1 * 1.25f,
                dxTop = -pullX * 0.55f - jitterX * 0.4f, dzTop = -pullZ * 0.55f - jitterZ * 0.4f,
                sweepU = true,
            )
            // Detached floating rock shards hovering gracefully beneath deep interior spires
            if (depthRing >= 3 && h2 > 0.72f) {
                val shardY = -tipDrop - (0.34f + h1 * 0.24f) * s
                val shardR = (0.11f + h1 * 0.05f) * s
                val sx = tipX + (h1 - 0.5f) * 0.38f * s
                val sz = tipZ + (h2 - 0.5f) * 0.38f * s
                rock.addPrism(sx, shardY - 0.14f * s, sz, 0f, shardY, shardR, sides = 5, u = 0.64f, capTop = false, capBottom = false, sweepU = true)
                rock.addPrism(sx, shardY, sz, shardR, shardY + 0.10f * s, 0f, sides = 5, u = 0.38f, capTop = false, capBottom = false, sweepU = true)
            }
        }
    }

    private fun emitCliffGarden(
        grid: IsleGrid, x: Int, z: Int, cx: Float, cz: Float, s: Float,
        rock: BucketMeshBuilder, foliage: BucketMeshBuilder,
    ) {
        val density = hash01(x, 0, z, 92)
        if (density > 0.60f) return
        val seed = hash01(x, 0, z, 91)
        val start = (seed * edges.size).toInt()
        for (i in edges.indices) {
            val (dx, dz) = edges[(start + i) % edges.size]
            if (grid.get(x + dx, 0, z + dz) != CellType.EMPTY) continue
            // Keep the center of a spillway clear.
            val side = if (grid.get(x, 0, z) == CellType.WATER) 0.40f else (seed - 0.5f) * 0.48f
            val ledge = edgePoint(cx, cz, dx, dz, side, -(0.13f + seed * 0.14f) * s, 0.49f)
            rock.addFrustum(
                ledge.x, ledge.y - 0.12f * s, ledge.z, 0.08f * s, 0.08f * s,
                ledge.y, 0.13f * s, 0.13f * s, u = 0.38f, topU = 0.12f,
            )
            val spread = if (density < 0.28f) 1 else 0
            for (j in -spread..spread) {
                val length = (0.30f + 0.65f * hash01(x, 0, z, 94 + j)) * s
                val root = edgePoint(cx, cz, dx, dz, side + j * 0.069f, ledge.y, 0.59f)
                val tip = edgePoint(cx, cz, dx, dz, side + j * 0.083f, ledge.y - length, 0.62f)
                foliage.addPrism(
                    tip.x, tip.y, tip.z, 0f, root.y, 0.027f * s, sides = 4, u = 0.72f,
                    capTop = false, dxTop = root.x - tip.x, dzTop = root.z - tip.z,
                )
                val leaf = root + (tip - root) * 0.57f
                foliage.addFoliageCluster(leaf.x, leaf.y, leaf.z, 0.032f * s, 0.068f * s, 0.032f * s,
                    sides = 4, uTop = 0.72f, uBot = 0.72f, angleOffset = seed)
            }
            break
        }
    }

    // =========================================================================
    // Rule 2: WATER_EMBANKMENT (石堤护岸)
    // =========================================================================
    private data class WaterStats(val hadEmbankment: Boolean, val waterfalls: Int, val spawnedBoat: Boolean = false)

    private fun emitWaterCell(
        grid: IsleGrid,
        x: Int, y: Int, z: Int,
        cx: Float, cy: Float, cz: Float, s: Float,
        rock: BucketMeshBuilder, water: BucketMeshBuilder, wall: BucketMeshBuilder,
        wood: BucketMeshBuilder, roof: BucketMeshBuilder,
        foliage: BucketMeshBuilder, glow: BucketMeshBuilder, bridges: Map<Int, BridgeSpec>,
        allowBoat: Boolean = false,
    ): WaterStats {
        val hs = s * 0.5f
        val basinTop = cy + 0.16f * s
        val waterY = cy + 0.39f * s
        // Keep wave crests below the reflection plane.
        val ripple = (hash01(x, y, z, 41) - 0.5f) * 0.008f * s

        // Solid dark basin floor beneath water (visible through translucent emerald water!)
        rock.addBox(cx - hs, cy, cz - hs, cx + hs, basinTop, cz + hs, u = 0.65f, topU = 0.86f, sweepU = true)

        // Stylized faceted 4-triangle water sheet with 2D caustic UVs inside the water band
        val openWater = isAdjacentTo(grid, x, y, z, CellType.WATER)
        val bandU = if (openWater) 0.45f else 0.16f
        val uL = BucketMeshBuilder.bandMinU(bandU)
        val uR = BucketMeshBuilder.bandMaxU(bandU)
        val uM = (uL + uR) * 0.5f
        val cPt = Vec3(cx, waterY + ripple, cz)
        val nw = Vec3(cx - hs, waterY, cz - hs)
        val ne = Vec3(cx + hs, waterY, cz - hs)
        val se = Vec3(cx + hs, waterY, cz + hs)
        val sw = Vec3(cx - hs, waterY, cz + hs)
        water.addTexturedTri(sw, se, cPt, uL, 0.06f, uR, 0.06f, uM, 0.50f)
        water.addTexturedTri(se, ne, cPt, uR, 0.06f, uR, 0.94f, uM, 0.50f)
        water.addTexturedTri(ne, nw, cPt, uR, 0.94f, uL, 0.94f, uM, 0.50f)
        water.addTexturedTri(nw, sw, cPt, uL, 0.94f, uL, 0.06f, uM, 0.50f)

        val above = grid.get(x, y + 1, z)
        val bridge = bridges[cellKey(x, y, z)] ?: bridges[cellKey(x, y + 1, z)]?.takeIf { it.elevated }
        var lightDx = 0
        var lightDz = 0
        var nearLotusBank = false
        var hadEmbankment = false
        var waterfalls = 0
        val curbW = 0.11f * s
        val curbTop = cy + 0.45f * s
        for ((dx, dz, tag) in edges) {
            val nb = grid.get(x + dx, y, z + dz)
            val upper = grid.get(x + dx, y + 1, z + dz)
            val nearBridge = nb == CellType.WATER &&
                (cellKey(x + dx, y, z + dz) in bridges || upper == CellType.STONE)
            val nearHouse = nb == CellType.HOUSE || upper == CellType.HOUSE
            if (nearHouse || nearBridge || nb == CellType.TREE || upper == CellType.TREE) nearLotusBank = true
            if (nearHouse || nearBridge || nb == CellType.PAVILION || upper == CellType.PAVILION) {
                lightDx = dx
                lightDz = dz
            }
            if (nb == CellType.WATER) continue
            if (y == 0 && nb == CellType.EMPTY) {
                emitWaterfall(cx, cz, waterY, s, dx, dz, hash01(x, y, z, 101 + dx + 2 * dz), water, wall)
                waterfalls++
                continue
            }
            hadEmbankment = true
            when (tag) {
                "W" -> wall.addBox(cx - hs, cy, cz - hs, cx - hs + curbW, curbTop, cz + hs, u = 0.88f, topU = 0.68f)
                "E" -> wall.addBox(cx + hs - curbW, cy, cz - hs, cx + hs, curbTop, cz + hs, u = 0.88f, topU = 0.68f)
                "N" -> wall.addBox(cx - hs, cy, cz - hs, cx + hs, curbTop, cz - hs + curbW, u = 0.88f, topU = 0.68f)
                "S" -> wall.addBox(cx - hs, cy, cz + hs - curbW, cx + hs, curbTop, cz + hs, u = 0.88f, topU = 0.68f)
            }
            // Waterside stone landing step when facing a HOUSE
            if (nb == CellType.HOUSE) {
                val stepLen = 0.24f * s
                val stepD = 0.18f * s
                when (tag) {
                    "W" -> wall.addBox(cx - hs + curbW, basinTop, cz - stepLen, cx - hs + curbW + stepD, waterY + 0.05f * s, cz + stepLen, u = 0.68f)
                    "E" -> wall.addBox(cx + hs - curbW - stepD, basinTop, cz - stepLen, cx + hs - curbW, waterY + 0.05f * s, cz + stepLen, u = 0.68f)
                    "N" -> wall.addBox(cx - stepLen, basinTop, cz - hs + curbW, cx + stepLen, waterY + 0.05f * s, cz - hs + curbW + stepD, u = 0.68f)
                    "S" -> wall.addBox(cx - stepLen, basinTop, cz + hs - curbW - stepD, cx + stepLen, waterY + 0.05f * s, cz + hs - curbW, u = 0.68f)
                }
            }
        }
        if (bridge != null) {
            lightDx = if (bridge.alongX) 0 else 1
            lightDz = if (bridge.alongX) 1 else 0
        } else if (above == CellType.HOUSE || above == CellType.PAVILION) {
            lightDx = 0
            lightDz = 1
        }
        val seed = hash01(x, y, z, 121)
        val alongZCanal = grid.get(x, y, z - 1) == CellType.WATER || grid.get(x, y, z + 1) == CellType.WATER
        val alongXCanal = grid.get(x - 1, y, z) == CellType.WATER || grid.get(x + 1, y, z) == CellType.WATER
        val spawnedBoat = allowBoat &&
            openWater &&
            bridge == null &&
            above == CellType.EMPTY &&
            x in 2..7 && z in 2..7 &&
            (alongZCanal || alongXCanal)
        val lotus = !spawnedBoat && openWater && bridge == null && above == CellType.EMPTY && (nearLotusBank || seed < 0.60f)
        if (spawnedBoat) {
            emitWupengBoat(cx, waterY, cz, s, alongX = alongXCanal && !alongZCanal, wood = wood, roof = roof, glow = glow)
        }
        if (lightDx != 0 || lightDz != 0) {
            // The 0.007-cell offset leaves 0.003 cells of clearance at the highest crest.
            val surface = waterY + 0.007f * s
            for (i in 0..2) {
                val d = if (bridge == null) 0.17f - i * 0.051f else 0.374f - i * 0.031f
                val mid = (hash01(x, y, z, 111 + i) - 0.5f) * 0.085f
                val w = 0.105f - i * 0.023f
                fun glint(distance: Float) {
                    fun pt(a: Float, b: Float) = edgePoint(cx, cz, lightDx, lightDz, mid + a, surface, distance + b)
                    glow.addQuad(pt(-w, 0f), pt(0f, 0.014f), pt(w, 0f), pt(0f, -0.014f), u = 0.18f)
                }
                glint(d)
                if (bridge != null) glint(-d)
            }
        } else if (!lotus && hash01(x, y, z, 53) > 0.45f) {
            water.addCenteredBox(cx, waterY + 0.008f * s, cz, 0.15f * s, 0.003f * s, 0.022f * s, u = 0.86f)
        }
        if (lotus) {
            // Place both pads opposite the light, inside the nearest landing step.
            val dz = if (lightDx == 0 && lightDz == 0) 1 else lightDz
            val py = waterY + 0.008f * s
            val lateral = seed * 0.07f
            val p = edgePoint(cx, cz, lightDx, dz, lateral - 0.105f, py, -0.11f)
            val q = edgePoint(cx, cz, lightDx, dz, lateral + 0.07f, py, -0.055f)
            emitLotusPad(foliage, p, 0.095f * s, seed * 10f, 0.15f)
            emitLotusPad(foliage, q, 0.061f * s, seed * 10f + 2f, 0.45f)
            if (seed < 0.25f || seed in 0.5f..0.60f) {
                foliage.addFoliageCluster(p.x, py + 0.034f * s, p.z, 0.034f * s, 0.052f * s, 0.034f * s,
                    sides = 5, uTop = 0.90f, uBot = 0.90f, angleOffset = seed)
            }
        }
        return WaterStats(hadEmbankment, waterfalls, spawnedBoat)
    }

    /**
     * Handcrafted miniature Jiangnan Wupeng awning boat (乌篷船) drifting along open village canals.
     */
    private fun emitWupengBoat(
        cx: Float, waterY: Float, cz: Float, s: Float,
        alongX: Boolean,
        wood: BucketMeshBuilder,
        roof: BucketMeshBuilder,
        glow: BucketMeshBuilder,
    ) {
        val halfLen = 0.27f * s
        val halfWid = 0.105f * s
        val hullH = 0.065f * s
        val canopyLen = 0.135f * s
        val canopyH = 0.105f * s

        // Tapered wooden hull
        wood.addFrustum(
            cx = cx, y0 = waterY - 0.012f * s, cz = cz,
            hx0 = if (alongX) halfLen * 0.72f else halfWid * 0.72f,
            hz0 = if (alongX) halfWid * 0.72f else halfLen * 0.72f,
            y1 = waterY + hullH,
            hx1 = if (alongX) halfLen else halfWid,
            hz1 = if (alongX) halfWid else halfLen,
            u = 0.22f, topU = 0.48f, capBottom = false, sweepU = true,
        )
        // Curved black-bamboo arched canopy (乌篷)
        roof.addFrustum(
            cx = cx, y0 = waterY + hullH, cz = cz,
            hx0 = if (alongX) canopyLen else halfWid * 0.88f,
            hz0 = if (alongX) halfWid * 0.88f else canopyLen,
            y1 = waterY + hullH + canopyH,
            hx1 = if (alongX) canopyLen * 0.86f else halfWid * 0.42f,
            hz1 = if (alongX) halfWid * 0.42f else canopyLen * 0.86f,
            u = 0.15f, topU = 0.45f, capBottom = false, sweepU = true,
        )
        // Tiny warm amber bow lantern
        val bowX = if (alongX) cx + halfLen * 0.78f else cx
        val bowZ = if (alongX) cz else cz + halfLen * 0.78f
        wood.addPrism(bowX, waterY + hullH, bowZ, 0.008f * s, waterY + hullH + 0.075f * s, 0.006f * s, sides = 4, u = 0.18f)
        glow.addPrism(bowX, waterY + hullH + 0.055f * s, bowZ, 0.024f * s, waterY + hullH + 0.105f * s, 0.018f * s, sides = 5, u = 0.85f)
    }

    private fun emitLotusPad(foliage: BucketMeshBuilder, center: Vec3, r: Float, angle: Float, u: Float) {
        // Leave a radial notch between the two raised tips of the cupped leaf.
        fun rim(i: Int): Vec3 {
            val a = angle + i * 0.72f
            return Vec3(center.x + r * cos(a), center.y + r * (if (i == 0 || i == 8) 0.14f else 0.06f),
                center.z + r * sin(a) * 0.84f)
        }
        var prev = rim(0)
        for (i in 1..8) {
            val next = rim(i)
            foliage.addTri(center, next, prev, u)
            prev = next
        }
    }

    private fun emitWaterfall(
        cx: Float, cz: Float, waterY: Float, s: Float, dx: Int, dz: Int, seed: Float,
        water: BucketMeshBuilder, wall: BucketMeshBuilder,
    ) {
        for (sign in intArrayOf(-1, 1)) {
            val lip = edgePoint(cx, cz, dx, dz, sign * 0.38f, waterY + 0.075f * s, 0.45f)
            wall.addFrustum(
                lip.x, 0f, lip.z, (0.06f + abs(dz) * 0.06f) * s, (0.06f + abs(dx) * 0.06f) * s,
                lip.y, (0.047f + abs(dz) * 0.052f) * s, (0.047f + abs(dx) * 0.052f) * s,
                u = 0.88f, topU = 0.68f, capBottom = false,
            )
        }
        for (lane in -1..1) {
            val side = lane * 0.18f
            val bottom = -(1.18f + seed * 0.18f + (1 - abs(lane)) * 0.14f) * s
            fun point(t: Float, sign: Int): Vec3 {
                val out = 0.5f + t * (0.36f - t * 0.11f)
                val y = waterY + (bottom - waterY) * t * t
                return edgePoint(cx, cz, dx, dz, side + sign * (0.09f - t * t * 0.019f), y, out)
            }
            var left = point(0f, -1)
            var right = point(0f, 1)
            for (i in 1..5) {
                val a = point(i / 5f, -1)
                val b = point(i / 5f, 1)
                val u = if (lane == 0 || i == 1) 0.16f else 0.52f
                val vTop = 0.05f + ((i - 1) / 5f) * 0.90f
                val vBot = 0.05f + (i / 5f) * 0.90f
                // Single-sided veil (WATER material uses MaterialCullingMode.NONE; eliminates redundant backface quads)
                water.addBandQuad(a, b, right, left, bandU = u, vBot = vBot, vTop = vTop, sweepU = false)
                left = a
                right = b
            }
            val lip = edgePoint(cx, cz, dx, dz, side, waterY, 0.51f)
            val foot = (left + right) * 0.5f
            // Sleek flattened white-foam mist plumes instead of spherical pom-poms
            water.addFoliageCluster(lip.x, lip.y, lip.z, 0.082f * s, 0.018f * s, 0.082f * s,
                sides = 6, uTop = 0.86f, uBot = 0.86f, angleOffset = seed)
            water.addFoliageCluster(foot.x, foot.y, foot.z, 0.098f * s, 0.026f * s, 0.098f * s,
                sides = 6, uTop = 0.86f, uBot = 0.86f, angleOffset = seed + lane)
        }
    }

    // =========================================================================
    // Rule 3: WATER_ARCH_BRIDGE (遇水成桥)
    // =========================================================================
    private fun emitArchBridge(
        cx: Float, baseY: Float, cz: Float, s: Float,
        alongX: Boolean,
        wall: BucketMeshBuilder,
        wood: BucketMeshBuilder,
        roof: BucketMeshBuilder,
        glow: BucketMeshBuilder,
    ) {
        val segments = 6
        val halfSpan = 0.60f * s
        val halfWidth = 0.30f * s
        val archRise = 0.38f * s
        val deckThick = 0.12f * s

        fun archY(t: Float): Float {
            // Smooth parabolic arch: t in [-1, 1] -> 0 at ends, archRise at center
            return baseY + archRise * (1f - t * t)
        }

        fun pt(along: Float, y: Float, across: Float): Vec3 =
            if (alongX) Vec3(cx + along, y, cz + across) else Vec3(cx + across, y, cz + along)

        // Stone abutments anchoring into both canal banks
        for (sign in intArrayOf(-1, 1)) {
            val a0 = sign * (halfSpan - 0.14f * s)
            val a1 = sign * (halfSpan + 0.05f * s)
            val lo = min(a0, a1)
            val hi = max(a0, a1)
            if (alongX) {
                wall.addBox(cx + lo, baseY - 0.24f * s, cz - halfWidth, cx + hi, baseY + 0.14f * s, cz + halfWidth, u = 0.88f, topU = 0.68f, sweepU = true)
            } else {
                wall.addBox(cx - halfWidth, baseY - 0.24f * s, cz + lo, cx + halfWidth, baseY + 0.14f * s, cz + hi, u = 0.88f, topU = 0.68f, sweepU = true)
            }
        }

        // Segmented curved stone arch + bright ivory-stone voussoir rim + side balustrades
        val rimOut = 0.016f * s
        val rimH = 0.048f * s
        for (i in 0 until segments) {
            val t0 = -1f + 2f * i / segments
            val t1 = -1f + 2f * (i + 1) / segments
            val a0 = t0 * halfSpan
            val a1 = t1 * halfSpan
            val y0Top = archY(t0) + deckThick
            val y1Top = archY(t1) + deckThick
            val y0Bot = archY(t0)
            val y1Bot = archY(t1)

            // Walkway top (carved bluestone slabs with 2D stone texture)
            val tl0 = pt(a0, y0Top, -halfWidth)
            val tr0 = pt(a0, y0Top, halfWidth)
            val tr1 = pt(a1, y1Top, halfWidth)
            val tl1 = pt(a1, y1Top, -halfWidth)
            if (alongX) {
                wall.addBandQuad(tr0, tr1, tl1, tl0, bandU = 0.68f, vBot = 0.06f, vTop = 0.94f, sweepU = true)
            } else {
                wall.addBandQuad(tl0, tl1, tr1, tr0, bandU = 0.68f, vBot = 0.06f, vTop = 0.94f, sweepU = true)
            }

            // Arch underside + two curved arch sides + crisp protruding white-stone arch voussoir trim
            val bl0 = pt(a0, y0Bot, -halfWidth)
            val br0 = pt(a0, y0Bot, halfWidth)
            val br1 = pt(a1, y1Bot, halfWidth)
            val bl1 = pt(a1, y1Bot, -halfWidth)
            val vr0 = pt(a0, y0Top - rimH, halfWidth + rimOut)
            val vr1 = pt(a1, y1Top - rimH, halfWidth + rimOut)
            val vrt0 = pt(a0, y0Top + 0.01f * s, halfWidth + rimOut)
            val vrt1 = pt(a1, y1Top + 0.01f * s, halfWidth + rimOut)
            val vl0 = pt(a0, y0Top - rimH, -halfWidth - rimOut)
            val vl1 = pt(a1, y1Top - rimH, -halfWidth - rimOut)
            val vlt0 = pt(a0, y0Top + 0.01f * s, -halfWidth - rimOut)
            val vlt1 = pt(a1, y1Top + 0.01f * s, -halfWidth - rimOut)
            if (alongX) {
                wall.addBandQuad(bl0, bl1, br1, br0, bandU = 0.90f, sweepU = true)
                wall.addBandQuad(br0, br1, tr1, tr0, bandU = 0.86f, sweepU = true)
                wall.addBandQuad(bl1, bl0, tl0, tl1, bandU = 0.86f, sweepU = true)
                wall.addBandQuad(vr0, vr1, vrt1, vrt0, bandU = 0.36f, sweepU = true)
                wall.addBandQuad(vl1, vl0, vlt0, vlt1, bandU = 0.36f, sweepU = true)
            } else {
                wall.addBandQuad(br0, br1, bl1, bl0, bandU = 0.90f, sweepU = true)
                wall.addBandQuad(bl0, bl1, tl1, tl0, bandU = 0.86f, sweepU = true)
                wall.addBandQuad(br1, br0, tr0, tr1, bandU = 0.86f, sweepU = true)
                wall.addBandQuad(vl0, vl1, vlt1, vlt0, bandU = 0.36f, sweepU = true)
                wall.addBandQuad(vr1, vr0, vrt0, vrt1, bandU = 0.36f, sweepU = true)
            }

            // Curved wooden handrails along both sides
            val railH = 0.17f * s
            val railT = 0.036f * s
            for (side in floatArrayOf(-halfWidth + railT, halfWidth - railT)) {
                val rl0 = pt(a0, y0Top + railH - railT, side - railT * 0.7f)
                val rr0 = pt(a0, y0Top + railH - railT, side + railT * 0.7f)
                val rr1 = pt(a1, y1Top + railH - railT, side + railT * 0.7f)
                val rl1 = pt(a1, y1Top + railH - railT, side - railT * 0.7f)
                val rtl0 = pt(a0, y0Top + railH, side - railT * 0.7f)
                val rtr0 = pt(a0, y0Top + railH, side + railT * 0.7f)
                val rtr1 = pt(a1, y1Top + railH, side + railT * 0.7f)
                val rtl1 = pt(a1, y1Top + railH, side - railT * 0.7f)
                wood.addQuad(rtr0, rtr1, rtl1, rtl0, u = 0.48f)
                wood.addQuad(rr0, rr1, rtr1, rtr0, u = 0.48f)
                wood.addQuad(rl1, rl0, rtl0, rtl1, u = 0.48f)
            }
        }

        // Baluster posts + 2 glowing crown post lanterns
        val postTs = floatArrayOf(-0.82f, -0.32f, 0.32f, 0.82f)
        for (t in postTs) {
            val a = t * halfSpan
            val yBase = archY(t) + deckThick
            val postH = 0.22f * s
            for (side in floatArrayOf(-halfWidth + 0.036f * s, halfWidth - 0.036f * s)) {
                val p = pt(a, yBase, side)
                wood.addCenteredBox(p.x, p.y + postH * 0.5f, p.z, 0.028f * s, postH * 0.5f, 0.028f * s, u = 0.22f)
            }
        }
        // Two glowing lanterns crowning the center arch posts!
        for (side in floatArrayOf(-halfWidth + 0.036f * s, halfWidth - 0.036f * s)) {
            val p = pt(0f, archY(0f) + deckThick + 0.24f * s, side)
            emitLantern(p.x, p.y, p.z, s * 0.92f, wood, roof, glow)
        }
    }

    // =========================================================================
    // Rule 4: CLIFF_PAVILION (临崖起亭)
    // =========================================================================
    private fun emitPavilion(
        grid: IsleGrid,
        x: Int, y: Int, z: Int,
        cx: Float, cy: Float, cz: Float, s: Float,
        wall: BucketMeshBuilder,
        roof: BucketMeshBuilder,
        wood: BucketMeshBuilder,
        glow: BucketMeshBuilder,
        isDoubleTier: Boolean,
    ) {
        val plinthH = 0.18f * s
        val pillarTop = cy + 0.86f * s
        val pillarOffset = 0.32f * s
        val pillarR = 0.042f * s

        // Stepped carved stone plinth
        wall.addCenteredBox(cx, cy + plinthH * 0.5f, cz, 0.46f * s, plinthH * 0.5f, 0.46f * s, u = 0.86f, topU = 0.68f)
        wall.addCenteredBox(cx, cy + plinthH + 0.03f * s, cz, 0.40f * s, 0.03f * s, 0.40f * s, u = 0.68f)

        // Four corner cedar pillars + overhead timber beam ring
        for (sx in floatArrayOf(-1f, 1f)) {
            for (sz in floatArrayOf(-1f, 1f)) {
                wood.addPrism(
                    cx + sx * pillarOffset, cy + plinthH, cz + sz * pillarOffset,
                    r0 = pillarR, y1 = pillarTop, r1 = pillarR * 0.92f,
                    sides = 6, u = 0.18f,
                )
            }
        }
        // Upper lintel beams
        wood.addCenteredBox(cx, pillarTop - 0.04f * s, cz - pillarOffset, pillarOffset, 0.04f * s, 0.036f * s, u = 0.48f)
        wood.addCenteredBox(cx, pillarTop - 0.04f * s, cz + pillarOffset, pillarOffset, 0.04f * s, 0.036f * s, u = 0.48f)
        wood.addCenteredBox(cx - pillarOffset, pillarTop - 0.04f * s, cz, 0.036f * s, 0.04f * s, pillarOffset, u = 0.48f)
        wood.addCenteredBox(cx + pillarOffset, pillarTop - 0.04f * s, cz, 0.036f * s, 0.04f * s, pillarOffset, u = 0.48f)

        // Carved Jiangnan seating balustrades (美人靠) on open sides not leading to a walkway
        val railY = cy + plinthH + 0.16f * s
        if (!isWalkableOrBuilding(grid.get(x, y, z - 1))) {
            wood.addCenteredBox(cx, railY, cz - pillarOffset, pillarOffset * 0.88f, 0.045f * s, 0.03f * s, u = 0.48f)
        }
        if (!isWalkableOrBuilding(grid.get(x, y, z + 1))) {
            wood.addCenteredBox(cx, railY, cz + pillarOffset, pillarOffset * 0.88f, 0.045f * s, 0.03f * s, u = 0.48f)
        }
        if (!isWalkableOrBuilding(grid.get(x - 1, y, z))) {
            wood.addCenteredBox(cx - pillarOffset, railY, cz, 0.03f * s, 0.045f * s, pillarOffset * 0.88f, u = 0.48f)
        }
        if (!isWalkableOrBuilding(grid.get(x + 1, y, z))) {
            wood.addCenteredBox(cx + pillarOffset, railY, cz, 0.03f * s, 0.045f * s, pillarOffset * 0.88f, u = 0.48f)
        }

        // Swept upturned pavilion roof (single tier for auto-cliff pavilion, grand double tier for PAVILION)
        if (isDoubleTier) {
            roof.addSweptOrientalRoof(
                cx = cx, baseY = pillarTop - 0.04f * s, cz = cz,
                halfX = 0.48f * s, halfZ = 0.48f * s,
                height = 0.34f * s,
                ridgeHalfX = 0.18f * s, ridgeHalfZ = 0.18f * s,
                eaveFlare = 0.24f, cornerLift = 0.22f,
            )
            // Upper lantern clerestory box between tiers
            wood.addCenteredBox(cx, pillarTop + 0.32f * s, cz, 0.22f * s, 0.09f * s, 0.22f * s, u = 0.48f)
            glow.addCenteredBox(cx, pillarTop + 0.32f * s, cz, 0.23f * s, 0.055f * s, 0.14f * s, u = 0.18f)
            glow.addCenteredBox(cx, pillarTop + 0.32f * s, cz, 0.14f * s, 0.055f * s, 0.23f * s, u = 0.18f)

            roof.addSweptOrientalRoof(
                cx = cx, baseY = pillarTop + 0.38f * s, cz = cz,
                halfX = 0.34f * s, halfZ = 0.34f * s,
                height = 0.34f * s,
                eaveFlare = 0.26f, cornerLift = 0.24f,
            )
            // Rooftop finial spire (宝顶)
            roof.addPrism(cx, pillarTop + 0.70f * s, cz, 0.055f * s, pillarTop + 0.86f * s, 0f, sides = 6, u = 0.76f)
        } else {
            roof.addSweptOrientalRoof(
                cx = cx, baseY = pillarTop - 0.04f * s, cz = cz,
                halfX = 0.46f * s, halfZ = 0.46f * s,
                height = 0.42f * s,
                eaveFlare = 0.24f, cornerLift = 0.22f,
            )
            roof.addPrism(cx, pillarTop + 0.36f * s, cz, 0.048f * s, pillarTop + 0.50f * s, 0f, sides = 6, u = 0.76f)
        }

        // Hanging warm central lantern inside the pavilion!
        emitLantern(cx, pillarTop - 0.16f * s, cz, s * 1.05f, wood, roof, glow)
    }

    // =========================================================================
    // Rule 5: WATER_PAVILION_STILTS (水榭吊脚)
    // =========================================================================
    private fun emitWaterStilts(
        grid: IsleGrid,
        x: Int, y: Int, z: Int,
        cx: Float, cy: Float, cz: Float, s: Float,
        wood: BucketMeshBuilder,
    ) {
        // Measure how far down to the first solid support or water floor
        var dropLayers = 1
        while (y - dropLayers > 0 && grid.get(x, y - dropLayers, z) == CellType.EMPTY) {
            dropLayers++
        }
        val stiltBottom = cy - dropLayers * s + 0.14f * s
        val offset = 0.34f * s
        val r = 0.038f * s
        for (sx in floatArrayOf(-1f, 1f)) {
            for (sz in floatArrayOf(-1f, 1f)) {
                wood.addPrism(cx + sx * offset, stiltBottom, cz + sz * offset, r, cy + 0.02f * s, r, sides = 5, u = 0.18f)
            }
        }
        // Horizontal bracing tie-beams
        val braceY = cy - 0.36f * s
        wood.addCenteredBox(cx, braceY, cz - offset, offset, 0.028f * s, 0.028f * s, u = 0.48f)
        wood.addCenteredBox(cx, braceY, cz + offset, offset, 0.028f * s, 0.028f * s, u = 0.48f)
        wood.addCenteredBox(cx - offset, braceY, cz, 0.028f * s, 0.028f * s, offset, u = 0.48f)
        wood.addCenteredBox(cx + offset, braceY, cz, 0.028f * s, 0.028f * s, offset, u = 0.48f)
    }

    // =========================================================================
    // Rules 6, 7, 8, 9, 10: HOUSE (连屋飞檐 / 马头墙 / 叠院腰檐 / 夜灯窗棂 / 廊檐红灯)
    // =========================================================================
    private data class HouseEmitStats(
        val connectedRoof: Boolean,
        val horseHeadGables: Int,
        val multiStoryCorridor: Boolean,
        val windows: Int,
        val lanterns: Int,
    )

    private fun emitHouseCell(
        grid: IsleGrid,
        x: Int, y: Int, z: Int,
        cx: Float, cy: Float, cz: Float, s: Float, hs: Float,
        wall: BucketMeshBuilder,
        roof: BucketMeshBuilder,
        wood: BucketMeshBuilder,
        glow: BucketMeshBuilder,
        cutawayOpenTop: Boolean = false,
    ): HouseEmitStats {
        val above = grid.get(x, y + 1, z)
        val hasUpperStructure = above == CellType.HOUSE || above == CellType.PAVILION
        val nW = grid.get(x - 1, y, z) == CellType.HOUSE
        val nE = grid.get(x + 1, y, z) == CellType.HOUSE
        val nN = grid.get(x, y, z - 1) == CellType.HOUSE
        val nS = grid.get(x, y, z + 1) == CellType.HOUSE

        // Expand slightly to merge cleanly across connected HOUSE walls, inset gracefully on free exteriors
        val xMin = cx - if (nW) hs else 0.43f * s
        val xMax = cx + if (nE) hs else 0.43f * s
        val zMin = cz - if (nN) hs else 0.43f * s
        val zMax = cz + if (nS) hs else 0.43f * s

        // Cull interior vertical wall faces shared between adjacent connected HOUSE cells
        var wallFaceMask = BucketMeshBuilder.FACE_TOP
        if (!nS) wallFaceMask = wallFaceMask or BucketMeshBuilder.FACE_FRONT
        if (!nN) wallFaceMask = wallFaceMask or BucketMeshBuilder.FACE_BACK
        if (!nE) wallFaceMask = wallFaceMask or BucketMeshBuilder.FACE_RIGHT
        if (!nW) wallFaceMask = wallFaceMask or BucketMeshBuilder.FACE_LEFT

        // Ground plinth for y == 0 (or standing above water)
        val plinthTop = if (y == 0) cy + 0.18f * s else cy + 0.06f * s
        wall.addBox(
            xMin - 0.015f * s, cy, zMin - 0.015f * s,
            xMax + 0.015f * s, plinthTop, zMax + 0.015f * s,
            u = 0.84f, topU = 0.68f, sweepU = true, faceMask = wallFaceMask or BucketMeshBuilder.FACE_BOTTOM,
        )

        // Crisp whitewashed Jiangnan plaster main body (full 2D plaster grain + eaves shadow texture)
        val wallTop = cy + s
        wall.addBox(
            xMin, plinthTop, zMin, xMax, wallTop, zMax,
            u = 0.14f, topU = 0.36f, includeBottom = false, sweepU = true, faceMask = wallFaceMask,
        )

        // Exposed dark cedar corner timber posts on free corners
        val postT = 0.036f * s
        if (!nW && !nN) wood.addBox(xMin - postT * 0.4f, plinthTop, zMin - postT * 0.4f, xMin + postT, wallTop, zMin + postT, u = 0.18f)
        if (!nE && !nN) wood.addBox(xMax - postT, plinthTop, zMin - postT * 0.4f, xMax + postT * 0.4f, wallTop, zMin + postT, u = 0.18f)
        if (!nW && !nS) wood.addBox(xMin - postT * 0.4f, plinthTop, zMax - postT, xMin + postT, wallTop, zMax + postT * 0.4f, u = 0.18f)
        if (!nE && !nS) wood.addBox(xMax - postT, plinthTop, zMax - postT, xMax + postT * 0.4f, wallTop, zMax + postT * 0.4f, u = 0.18f)

        // Rule 9 & 10: Glowing lattice windows, doorways & hanging eave lanterns on exposed facades
        var windows = 0
        var lanterns = 0
        for ((dx, dz, tag) in edges) {
            val nb = grid.get(x + dx, y, z + dz)
            if (nb == CellType.HOUSE) continue
            val isExposed = nb == CellType.EMPTY || nb == CellType.WATER || nb == CellType.TREE || nb == CellType.STONE
            if (!isExposed) continue

            val isDoorFace = y == 0 && nb == CellType.STONE
            emitFacadeWindowOrDoor(dx, dz, plinthTop, wallTop, cx, cz, s, isDoorFace, wood, glow)
            windows++

            // Hang glowing red lantern under eaves facing WATER or STONE walkway (deterministic rhythm)
            val wantsLantern = (nb == CellType.WATER || (nb == CellType.STONE && ((x + z + y) % 2 == 0))) && lanterns < 2
            if (wantsLantern) {
                val lx = when (tag) {
                    "W" -> xMin - 0.08f * s
                    "E" -> xMax + 0.08f * s
                    else -> cx
                }
                val lz = when (tag) {
                    "N" -> zMin - 0.08f * s
                    "S" -> zMax + 0.08f * s
                    else -> cz
                }
                val offset = if (isDoorFace) 0.30f * s else 0f
                emitLantern(lx + dz * offset, wallTop - 0.15f * s, lz - dx * offset, s * 0.88f, wood, roof, glow)
                lanterns++
            }
        }

        // Rule 8: MULTI_STORY_CORRIDOR (or true architectural cross-section cut in cutaway mode)
        if (hasUpperStructure || cutawayOpenTop) {
            val eaveOver = 0.11f * s
            val eaveY0 = wallTop - 0.09f * s
            val eaveY1 = wallTop + 0.02f * s
            if (cutawayOpenTop) {
                // True architectural cross-section: exposed cedar floor joists + warm recessed hearth slab
                wood.addBox(
                    xMin - 0.018f * s, wallTop - 0.045f * s, zMin - 0.018f * s,
                    xMax + 0.018f * s, wallTop + 0.008f * s, zMax + 0.018f * s,
                    u = 0.48f, topU = 0.22f, sweepU = true,
                )
                val joistSpanX = (xMax - xMin) * 0.46f
                val joistSpanZ = (zMax - zMin) * 0.46f
                for (step in intArrayOf(-1, 0, 1)) {
                    val jz = (zMin + zMax) * 0.5f + step * joistSpanZ * 0.62f
                    wood.addCenteredBox((xMin + xMax) * 0.5f, wallTop + 0.024f * s, jz, joistSpanX, 0.016f * s, 0.026f * s, u = 0.18f, sweepU = true)
                }
                glow.addCenteredBox((xMin + xMax) * 0.5f, wallTop + 0.014f * s, (zMin + zMax) * 0.5f, joistSpanX * 0.52f, 0.008f * s, joistSpanZ * 0.52f, u = 0.18f)
            } else {
                // Projecting waist skirt eave (腰檐) around exposed perimeter
                roof.addFrustum(
                    cx = (xMin + xMax) * 0.5f,
                    y0 = eaveY0,
                    cz = (zMin + zMax) * 0.5f,
                    hx0 = (xMax - xMin) * 0.5f + eaveOver,
                    hz0 = (zMax - zMin) * 0.5f + eaveOver,
                    y1 = eaveY1,
                    hx1 = (xMax - xMin) * 0.5f,
                    hz1 = (zMax - zMin) * 0.5f,
                    u = 0.45f,
                    capTop = false,
                    sweepU = true,
                )
                // Wooden cornice beam band
                wood.addBox(
                    xMin - 0.02f * s, eaveY0 - 0.04f * s, zMin - 0.02f * s,
                    xMax + 0.02f * s, eaveY0, zMax + 0.02f * s,
                    u = 0.48f,
                    sweepU = true,
                )
            }
            return HouseEmitStats(
                connectedRoof = false,
                horseHeadGables = 0,
                multiStoryCorridor = true,
                windows = windows,
                lanterns = lanterns,
            )
        }

        // Rule 6 & 7: CONNECTED_EAVES_ROOF + HORSE_HEAD_GABLE on topmost story
        val hasX = nW || nE
        val hasZ = nN || nS
        val connected = hasX || hasZ
        var gables = 0
        val roofBaseY = wallTop - 0.02f * s
        val roofH = 0.46f * s

        when {
            !hasX && !hasZ -> {
                // Standalone Jiangnan house: iconic hipped swept upturned roof + ornate ridge
                roof.addSweptOrientalRoof(
                    cx = cx, baseY = roofBaseY, cz = cz,
                    halfX = 0.47f * s, halfZ = 0.47f * s,
                    height = roofH,
                    ridgeHalfX = 0.16f * s, ridgeHalfZ = 0f,
                    eaveFlare = 0.22f, cornerLift = 0.20f,
                )
                roof.addCenteredBox(cx, roofBaseY + roofH + 0.025f * s, cz, 0.19f * s, 0.028f * s, 0.032f * s, u = 0.76f)
            }

            hasX && !hasZ -> {
                // Continuous X-axis connected pitched roof + seamless ridgepole
                val rx0 = cx - if (nW) hs else 0.47f * s
                val rx1 = cx + if (nE) hs else 0.47f * s
                val rcx = (rx0 + rx1) * 0.5f
                val rhx = (rx1 - rx0) * 0.5f
                emitConnectedGableRoof(roof, rcx, roofBaseY, cz, rhx, 0.54f * s, roofH, alongX = true)

                // Rule 7: Stepped horse-head firewall gable (马头墙) at free X ends
                if (!nW) {
                    emitHorseHeadGable(wall, roof, xMin, wallTop, cz, s, alongX = true, sign = -1f)
                    gables++
                }
                if (!nE) {
                    emitHorseHeadGable(wall, roof, xMax, wallTop, cz, s, alongX = true, sign = 1f)
                    gables++
                }
            }

            hasZ && !hasX -> {
                // Continuous Z-axis connected pitched roof + seamless ridgepole
                val rz0 = cz - if (nN) hs else 0.47f * s
                val rz1 = cz + if (nS) hs else 0.47f * s
                val rcz = (rz0 + rz1) * 0.5f
                val rhz = (rz1 - rz0) * 0.5f
                emitConnectedGableRoof(roof, cx, roofBaseY, rcz, 0.54f * s, rhz, roofH, alongX = false)

                if (!nN) {
                    emitHorseHeadGable(wall, roof, cx, wallTop, zMin, s, alongX = false, sign = -1f)
                    gables++
                }
                if (!nS) {
                    emitHorseHeadGable(wall, roof, cx, wallTop, zMax, s, alongX = false, sign = 1f)
                    gables++
                }
            }

            else -> {
                // L / T / Cross junction: intersecting swept cross-gable roofs!
                val rx0 = cx - if (nW) hs else 0.48f * s
                val rx1 = cx + if (nE) hs else 0.48f * s
                val rz0 = cz - if (nN) hs else 0.48f * s
                val rz1 = cz + if (nS) hs else 0.48f * s
                emitConnectedGableRoof(roof, (rx0 + rx1) * 0.5f, roofBaseY, cz, (rx1 - rx0) * 0.5f, 0.50f * s, roofH, alongX = true)
                emitConnectedGableRoof(roof, cx, roofBaseY, (rz0 + rz1) * 0.5f, 0.50f * s, (rz1 - rz0) * 0.5f, roofH, alongX = false)
                // Central finial crowning the ridge intersection
                roof.addPrism(cx, roofBaseY + roofH, cz, 0.055f * s, roofBaseY + roofH + 0.14f * s, 0f, sides = 4, u = 0.76f)
            }
        }

        // Cap only exposed ridge ends, including the short arms of a junction.
        val top = roofBaseY + roofH
        if (hasX || !connected) {
            val reach = if (connected) 0.38f else 0.16f
            if (!nW) emitChiwen(roof, cx, top, cz, s, -1, 0, reach)
            if (!nE) emitChiwen(roof, cx, top, cz, s, 1, 0, reach)
        }
        if (hasZ) {
            if (!nN) emitChiwen(roof, cx, top, cz, s, 0, -1, 0.38f)
            if (!nS) emitChiwen(roof, cx, top, cz, s, 0, 1, 0.38f)
        }
        return HouseEmitStats(
            connectedRoof = connected,
            horseHeadGables = gables,
            multiStoryCorridor = false,
            windows = windows,
            lanterns = lanterns,
        )
    }

    private fun emitChiwen(
        roof: BucketMeshBuilder, cx: Float, top: Float, cz: Float, s: Float,
        dx: Int, dz: Int, reach: Float,
    ) {
        // A squat inward-facing muzzle and a swept, tapering tail above the gable coping.
        val jaw = edgePoint(cx, cz, dx, dz, 0f, top + 0.027f * s, reach)
        val brow = edgePoint(cx, cz, dx, dz, 0f, top + 0.125f * s, reach - 0.021f)
        val crest = edgePoint(cx, cz, dx, dz, 0f, top + 0.188f * s, reach + 0.045f)
        roof.addPrism(jaw.x, jaw.y, jaw.z, 0.063f * s, brow.y, 0.055f * s, sides = 5,
            u = 0.76f, capTop = false, capBottom = false, dxTop = brow.x - jaw.x, dzTop = brow.z - jaw.z)
        roof.addPrism(brow.x, brow.y, brow.z, 0.055f * s, crest.y, 0.038f * s, sides = 5,
            u = 0.76f, capTop = false, capBottom = false, dxTop = crest.x - brow.x, dzTop = crest.z - brow.z)
        roof.addPrism(crest.x, crest.y, crest.z, 0.038f * s, top + 0.265f * s, 0f, sides = 5,
            u = 0.76f, capBottom = false, dxTop = dx * 0.024f * s, dzTop = dz * 0.024f * s)
        val nose = edgePoint(cx, cz, dx, dz, 0f, top + 0.073f * s, reach - 0.065f)
        roof.addCenteredBox(nose.x, nose.y, nose.z, 0.037f * s, 0.025f * s, 0.037f * s, u = 0.76f)
    }

    private fun emitConnectedGableRoof(
        roof: BucketMeshBuilder,
        cx: Float, baseY: Float, cz: Float,
        halfX: Float, halfZ: Float,
        height: Float,
        alongX: Boolean,
    ) {
        val topY = baseY + height
        val eaveLip = 0.04f * (if (alongX) halfZ else halfX)
        if (alongX) {
            // Slopes down toward +Z and -Z; ridge runs along X from cx - halfX to cx + halfX
            val wRidge = Vec3(cx - halfX, topY, cz)
            val eRidge = Vec3(cx + halfX, topY, cz)
            val sw = Vec3(cx - halfX, baseY, cz + halfZ)
            val se = Vec3(cx + halfX, baseY, cz + halfZ)
            val nw = Vec3(cx - halfX, baseY, cz - halfZ)
            val ne = Vec3(cx + halfX, baseY, cz - halfZ)
            // Upturned slight eave flare strips
            val swMid = Vec3(cx - halfX, baseY + height * 0.28f, cz + halfZ * 0.78f)
            val seMid = Vec3(cx + halfX, baseY + height * 0.28f, cz + halfZ * 0.78f)
            val nwMid = Vec3(cx - halfX, baseY + height * 0.28f, cz - halfZ * 0.78f)
            val neMid = Vec3(cx + halfX, baseY + height * 0.28f, cz - halfZ * 0.78f)

            // Upper steep slopes
            roof.addRibbedSlope(swMid, seMid, eRidge, wRidge, count = 5)
            roof.addRibbedSlope(neMid, nwMid, wRidge, eRidge, count = 5)
            // Lower flaring eave skirt
            roof.addQuad(sw, se, seMid, swMid, u = 0.45f)
            roof.addQuad(ne, nw, nwMid, neMid, u = 0.45f)
            // Gable end triangles (closed solid)
            roof.addTri(nw, sw, wRidge, u = 0.45f)
            roof.addTri(se, ne, eRidge, u = 0.45f)
            // Ridgepole beam (正脊)
            roof.addCenteredBox(cx, topY + eaveLip, cz, halfX, 0.030f * IsleSpec.CELL_SIZE, 0.036f * IsleSpec.CELL_SIZE, u = 0.76f)
        } else {
            // Slopes down toward +X and -X; ridge runs along Z
            val nRidge = Vec3(cx, topY, cz - halfZ)
            val sRidge = Vec3(cx, topY, cz + halfZ)
            val nw = Vec3(cx - halfX, baseY, cz - halfZ)
            val sw = Vec3(cx - halfX, baseY, cz + halfZ)
            val ne = Vec3(cx + halfX, baseY, cz - halfZ)
            val se = Vec3(cx + halfX, baseY, cz + halfZ)
            val nwMid = Vec3(cx - halfX * 0.78f, baseY + height * 0.28f, cz - halfZ)
            val swMid = Vec3(cx - halfX * 0.78f, baseY + height * 0.28f, cz + halfZ)
            val neMid = Vec3(cx + halfX * 0.78f, baseY + height * 0.28f, cz - halfZ)
            val seMid = Vec3(cx + halfX * 0.78f, baseY + height * 0.28f, cz + halfZ)

            roof.addRibbedSlope(nwMid, swMid, sRidge, nRidge, count = 5)
            roof.addRibbedSlope(seMid, neMid, nRidge, sRidge, count = 5)
            roof.addQuad(nw, sw, swMid, nwMid, u = 0.45f)
            roof.addQuad(se, ne, neMid, seMid, u = 0.45f)
            roof.addTri(sw, se, sRidge, u = 0.45f)
            roof.addTri(ne, nw, nRidge, u = 0.45f)
            roof.addCenteredBox(cx, topY + eaveLip, cz, 0.036f * IsleSpec.CELL_SIZE, 0.030f * IsleSpec.CELL_SIZE, halfZ, u = 0.76f)
        }
    }

    /**
     * Rule 7: Iconic 3-stepped Huizhou / Jiangnan horse-head firewall gable (马头墙).
     */
    private fun emitHorseHeadGable(
        wall: BucketMeshBuilder,
        roof: BucketMeshBuilder,
        gx: Float, wallTop: Float, gz: Float, s: Float,
        alongX: Boolean, sign: Float,
    ) {
        val thick = 0.065f * s
        val copingOver = 0.045f * s
        val copingH = 0.035f * s
        val tierWidths = floatArrayOf(0.45f * s, 0.29f * s, 0.14f * s)
        val tierHeights = floatArrayOf(0.20f * s, 0.38f * s, 0.56f * s)

        for (i in 0..2) {
            val w = tierWidths[i]
            val h = tierHeights[i]
            val baseY = if (i == 0) wallTop - 0.02f * s else wallTop + tierHeights[i - 1]
            if (alongX) {
                val wx = gx + sign * (thick * 0.4f)
                wall.addBox(wx - thick * 0.5f, baseY, gz - w, wx + thick * 0.5f, wallTop + h, gz + w, u = 0.14f)
                roof.addBox(
                    wx - thick * 0.5f - copingOver, wallTop + h, gz - w - copingOver * 0.7f,
                    wx + thick * 0.5f + copingOver, wallTop + h + copingH, gz + w + copingOver * 0.7f,
                    u = 0.92f,
                )
            } else {
                val wz = gz + sign * (thick * 0.4f)
                wall.addBox(gx - w, baseY, wz - thick * 0.5f, gx + w, wallTop + h, wz + thick * 0.5f, u = 0.14f)
                roof.addBox(
                    gx - w - copingOver * 0.7f, wallTop + h, wz - thick * 0.5f - copingOver,
                    gx + w + copingOver * 0.7f, wallTop + h + copingH, wz + thick * 0.5f + copingOver,
                    u = 0.92f,
                )
            }
        }
    }

    private val windowOutline = arrayOf(-1f to -1f, 1f to -1f, 1f to 1f, -1f to 1f)
    private val moonGate = arrayOf(
        -0.42f to -1f, 0.42f to -1f, 1f to -0.42f, 1f to 0.42f,
        0.42f to 1f, -0.42f to 1f, -1f to 0.42f, -1f to -0.42f,
    )

    private fun emitFacadeWindowOrDoor(
        dx: Int, dz: Int,
        plinthTop: Float, wallTop: Float, cx: Float, cz: Float, s: Float,
        isDoor: Boolean,
        wood: BucketMeshBuilder,
        glow: BucketMeshBuilder,
    ) {
        val outline = if (isDoor) moonGate else windowOutline
        val width = if (isDoor) 0.18f else 0.173f
        // Set the threshold at the courtyard slab instead of burying it behind the stone.
        val y0 = if (isDoor) 0.51f * s else plinthTop + 0.23f * s
        val y1 = wallTop - (if (isDoor) 0.19f else 0.17f) * s
        val yc = (y0 + y1) * 0.5f
        val height = (y1 - y0) / (2f * s)
        fun pt(a: Float, b: Float, depth: Float) = edgePoint(cx, cz, dx, dz, a, yc + b * s, depth)
        fun ring(inset: Float, depth: Float) = Array(outline.size) { i ->
            val (a, b) = outline[i]
            pt(a * (width - inset), b * (height - inset), depth)
        }
        val outer = ring(0f, 0.43f)
        val trim = ring(0.026f, 0.462f)
        val pane = ring(0.026f, 0.441f)
        val center = pt(0f, 0f, 0.441f)
        val uMin = BucketMeshBuilder.bandMinU(0.18f)
        val uMax = BucketMeshBuilder.bandMaxU(0.18f)
        val uMid = (uMin + uMax) * 0.5f
        for (i in outline.indices) {
            val j = (i + 1) % outline.size
            val (ai, bi) = outline[i]
            val (aj, bj) = outline[j]
            val ui = uMid + ai * (uMax - uMid) * 0.92f
            val vi = 0.50f + bi * 0.44f
            val uj = uMid + aj * (uMax - uMid) * 0.92f
            val vj = 0.50f + bj * 0.44f
            wood.addQuad(outer[i], outer[j], trim[j], trim[i], u = 0.22f)
            wood.addQuad(trim[i], trim[j], pane[j], pane[i], u = 0.18f)
            glow.addTexturedTri(center, pane[i], pane[j], uMid, 0.50f, ui, vi, uj, vj)
        }
        val h = height - 0.026f
        val w = width - 0.026f
        wood.addQuad(pt(-0.009f, -h, 0.452f), pt(0.009f, -h, 0.452f),
            pt(0.009f, h, 0.452f), pt(-0.009f, h, 0.452f), u = 0.48f)
        if (isDoor) {
            // The lintel and inset tablet sit below the upper storey's waist eave.
            val lintel = pt(0f, height + 0.025f, 0.45f)
            val hx = if (dx == 0) 0.19f else 0.024f
            val hz = if (dx == 0) 0.024f else 0.19f
            wood.addCenteredBox(lintel.x, lintel.y, lintel.z, hx * s, 0.025f * s, hz * s, u = 0.18f)
            wood.addQuad(pt(-0.105f, height + 0.01f, 0.475f), pt(0.105f, height + 0.01f, 0.475f),
                pt(0.086f, height + 0.04f, 0.475f), pt(-0.086f, height + 0.04f, 0.475f), u = 0.48f)
        } else {
            wood.addQuad(pt(-w, -0.009f, 0.454f), pt(w, -0.009f, 0.454f),
                pt(w, 0.009f, 0.454f), pt(-w, 0.009f, 0.454f), u = 0.48f)
            val diamond = arrayOf(pt(0f, -0.09f, 0.456f), pt(0.08f, 0f, 0.456f),
                pt(0f, 0.09f, 0.456f), pt(-0.08f, 0f, 0.456f))
            val mid = pt(0f, 0f, 0.456f)
            for (i in diamond.indices) {
                val a = diamond[i]
                val b = diamond[(i + 1) % 4]
                wood.addQuad(a, b, b + (mid - b) * 0.22f, a + (mid - a) * 0.22f, u = 0.48f)
            }
        }
    }

    /**
     * Rule 10: Faceted octagonal hanging glowing Oriental lantern (红灯笼).
     */
    private fun emitLantern(
        lx: Float, ly: Float, lz: Float, s: Float,
        wood: BucketMeshBuilder,
        roof: BucketMeshBuilder,
        glow: BucketMeshBuilder,
    ) {
        val bodyH = 0.13f * s
        val rMid = 0.058f * s
        val rCap = 0.036f * s
        // Hanging stem
        wood.addPrism(lx, ly + bodyH * 0.5f, lz, 0.010f * s, ly + bodyH * 0.5f + 0.06f * s, 0.010f * s, sides = 4, u = 0.18f)
        // Top & bottom dark timber caps placed in WOOD bucket (eliminates dirtying 7k-vert ROOF bucket on bridge edits!)
        wood.addPrism(lx, ly + bodyH * 0.38f, lz, rCap, ly + bodyH * 0.52f, rCap * 0.7f, sides = 6, u = 0.18f)
        wood.addPrism(lx, ly - bodyH * 0.52f, lz, rCap * 0.7f, ly - bodyH * 0.38f, rCap, sides = 6, u = 0.18f)
        // Glowing red/amber faceted body
        glow.addPrism(lx, ly - bodyH * 0.38f, lz, rCap, ly, rMid, sides = 6, u = 0.85f, capTop = false)
        glow.addPrism(lx, ly, lz, rMid, ly + bodyH * 0.38f, rCap, sides = 6, u = 0.85f, capBottom = false)
    }

    // =========================================================================
    // Rule 11: COURTYARD_STONE_PLAZA (石阶庭院与栏杆)
    // =========================================================================
    private fun emitStonePlaza(
        grid: IsleGrid,
        x: Int, y: Int, z: Int,
        cx: Float, cy: Float, cz: Float, s: Float,
        wall: BucketMeshBuilder,
        wood: BucketMeshBuilder,
    ): Boolean {
        val hs = s * 0.5f
        val above = grid.get(x, y + 1, z)
        val hasAbove = above != CellType.EMPTY

        if (hasAbove) {
            // Cull interior vertical faces shared with adjacent full-height solid foundation blocks
            fun isCoveredSolid(nx: Int, nz: Int): Boolean {
                val nb = grid.get(nx, y, nz)
                return nb == CellType.HOUSE || (nb == CellType.STONE && grid.get(nx, y + 1, nz) != CellType.EMPTY)
            }
            var mask = BucketMeshBuilder.FACE_TOP or BucketMeshBuilder.FACE_BOTTOM
            if (!isCoveredSolid(x, z + 1)) mask = mask or BucketMeshBuilder.FACE_FRONT
            if (!isCoveredSolid(x, z - 1)) mask = mask or BucketMeshBuilder.FACE_BACK
            if (!isCoveredSolid(x + 1, z)) mask = mask or BucketMeshBuilder.FACE_RIGHT
            if (!isCoveredSolid(x - 1, z)) mask = mask or BucketMeshBuilder.FACE_LEFT
            wall.addBox(cx - hs, cy, cz - hs, cx + hs, cy + s, cz + hs, u = 0.86f, topU = 0.68f, sweepU = true, faceMask = mask)
            return false
        }

        // Open courtyard / terrace flagstone plaza with 2D bluestone grout texture
        val topY = cy + 0.54f * s
        wall.addBox(cx - hs, cy, cz - hs, cx + hs, topY - 0.06f * s, cz + hs, u = 0.88f, topU = 0.68f, sweepU = true)
        wall.addBox(cx - 0.45f * s, topY - 0.06f * s, cz - 0.45f * s, cx + 0.45f * s, topY, cz + 0.45f * s, u = 0.68f, topU = 0.66f, sweepU = true)

        // Openwork Jiangnan courtyard balustrade (twin corner stone posts + mid stone rail + cedar handrail)
        var placedRail = false
        val railH = 0.145f * s
        val railT = 0.042f * s
        val postHalf = 0.036f * s
        for ((dx, dz, tag) in edges) {
            val nb = grid.get(x + dx, y, z + dz)
            if (nb == CellType.EMPTY || nb == CellType.WATER) {
                placedRail = true
                when (tag) {
                    "W" -> {
                        val rx = cx - hs + railT * 0.5f
                        wall.addCenteredBox(rx, topY + railH * 0.52f, cz - hs + 0.08f * s, postHalf, railH * 0.52f, postHalf, u = 0.72f, sweepU = true)
                        wall.addCenteredBox(rx, topY + railH * 0.52f, cz + hs - 0.08f * s, postHalf, railH * 0.52f, postHalf, u = 0.72f, sweepU = true)
                        wall.addBox(cx - hs + 0.008f * s, topY + 0.045f * s, cz - hs + 0.08f * s, cx - hs + railT - 0.008f * s, topY + 0.095f * s, cz + hs - 0.08f * s, u = 0.68f, sweepU = true)
                        wood.addBox(cx - hs - 0.006f * s, topY + railH, cz - hs + 0.03f * s, cx - hs + railT + 0.006f * s, topY + railH + 0.025f * s, cz + hs - 0.03f * s, u = 0.48f, sweepU = true)
                    }
                    "E" -> {
                        val rx = cx + hs - railT * 0.5f
                        wall.addCenteredBox(rx, topY + railH * 0.52f, cz - hs + 0.08f * s, postHalf, railH * 0.52f, postHalf, u = 0.72f, sweepU = true)
                        wall.addCenteredBox(rx, topY + railH * 0.52f, cz + hs - 0.08f * s, postHalf, railH * 0.52f, postHalf, u = 0.72f, sweepU = true)
                        wall.addBox(cx + hs - railT + 0.008f * s, topY + 0.045f * s, cz - hs + 0.08f * s, cx + hs - 0.008f * s, topY + 0.095f * s, cz + hs - 0.08f * s, u = 0.68f, sweepU = true)
                        wood.addBox(cx + hs - railT - 0.006f * s, topY + railH, cz - hs + 0.03f * s, cx + hs + 0.006f * s, topY + railH + 0.025f * s, cz + hs - 0.03f * s, u = 0.48f, sweepU = true)
                    }
                    "N" -> {
                        val rz = cz - hs + railT * 0.5f
                        wall.addCenteredBox(cx - hs + 0.08f * s, topY + railH * 0.52f, rz, postHalf, railH * 0.52f, postHalf, u = 0.72f, sweepU = true)
                        wall.addCenteredBox(cx + hs - 0.08f * s, topY + railH * 0.52f, rz, postHalf, railH * 0.52f, postHalf, u = 0.72f, sweepU = true)
                        wall.addBox(cx - hs + 0.08f * s, topY + 0.045f * s, cz - hs + 0.008f * s, cx + hs - 0.08f * s, topY + 0.095f * s, cz - hs + railT - 0.008f * s, u = 0.68f, sweepU = true)
                        wood.addBox(cx - hs + 0.03f * s, topY + railH, cz - hs - 0.006f * s, cx + hs - 0.03f * s, topY + railH + 0.025f * s, cz - hs + railT + 0.006f * s, u = 0.48f, sweepU = true)
                    }
                    "S" -> {
                        val rz = cz + hs - railT * 0.5f
                        wall.addCenteredBox(cx - hs + 0.08f * s, topY + railH * 0.52f, rz, postHalf, railH * 0.52f, postHalf, u = 0.72f, sweepU = true)
                        wall.addCenteredBox(cx + hs - 0.08f * s, topY + railH * 0.52f, rz, postHalf, railH * 0.52f, postHalf, u = 0.72f, sweepU = true)
                        wall.addBox(cx - hs + 0.08f * s, topY + 0.045f * s, cz + hs - railT + 0.008f * s, cx + hs - 0.08f * s, topY + 0.095f * s, cz + hs - 0.008f * s, u = 0.68f, sweepU = true)
                        wood.addBox(cx - hs + 0.03f * s, topY + railH, cz + hs - railT - 0.006f * s, cx + hs - 0.03f * s, topY + railH + 0.025f * s, cz + hs + 0.006f * s, u = 0.48f, sweepU = true)
                    }
                }
            }
        }
        return placedRail
    }

    // =========================================================================
    // Rule 12: SCULPTED_CANOPY_TREE (临水垂柳 / 翠林 / 崖松)
    // =========================================================================
    private fun emitTreeCell(
        grid: IsleGrid,
        x: Int, y: Int, z: Int,
        cx: Float, cy: Float, cz: Float, s: Float,
        rock: BucketMeshBuilder,
        wall: BucketMeshBuilder,
        wood: BucketMeshBuilder,
        foliage: BucketMeshBuilder,
    ): Boolean {
        val h1 = hash01(x, y, z, 71)
        val h2 = hash01(x, y, z, 83)
        val hs = s * 0.5f

        // Ground planter curb when y == 0
        val baseY = if (y == 0) {
            wall.addBox(cx - hs, cy, cz - hs, cx + hs, cy + 0.30f * s, cz + hs, u = 0.86f, topU = 0.68f)
            rock.addCenteredBox(cx, cy + 0.34f * s, cz, 0.38f * s, 0.06f * s, 0.38f * s, u = 0.14f)
            cy + 0.38f * s
        } else {
            cy
        }

        // Check adjacent water for weeping willow rule (keep presence separate from lean vector
        // so trees flanked by water on opposite or all 4 sides still evolve into weeping willows).
        var hasAdjacentWater = false
        var waterDx = 0f
        var waterDz = 0f
        if (grid.get(x - 1, y, z) == CellType.WATER || (y > 0 && grid.get(x - 1, y - 1, z) == CellType.WATER)) {
            hasAdjacentWater = true
            waterDx -= 1f
        }
        if (grid.get(x + 1, y, z) == CellType.WATER || (y > 0 && grid.get(x + 1, y - 1, z) == CellType.WATER)) {
            hasAdjacentWater = true
            waterDx += 1f
        }
        if (grid.get(x, y, z - 1) == CellType.WATER || (y > 0 && grid.get(x, y - 1, z - 1) == CellType.WATER)) {
            hasAdjacentWater = true
            waterDz -= 1f
        }
        if (grid.get(x, y, z + 1) == CellType.WATER || (y > 0 && grid.get(x, y - 1, z + 1) == CellType.WATER)) {
            hasAdjacentWater = true
            waterDz += 1f
        }
        val isWillow = hasAdjacentWater
        val waterLen = hypot(waterDx.toDouble(), waterDz.toDouble()).toFloat()
        val dirX = if (waterLen > 1e-4f) waterDx / waterLen else 0f
        val dirZ = if (waterLen > 1e-4f) waterDz / waterLen else 0f
        val isGrove = isAdjacentTo(grid, x, y, z, CellType.TREE)
        val isCliffPine = !isWillow && y >= 2

        val trunkH = (if (isGrove) 0.72f else 0.58f) * s + h1 * 0.14f * s
        val leanX = if (isWillow && waterLen > 1e-4f) dirX * 0.22f * s else (h1 - 0.5f) * 0.12f * s
        val leanZ = if (isWillow && waterLen > 1e-4f) dirZ * 0.22f * s else (h2 - 0.5f) * 0.12f * s

        // Tapered leaning trunk
        wood.addPrism(
            cx = cx, y0 = baseY, cz = cz,
            r0 = 0.075f * s,
            y1 = baseY + trunkH,
            r1 = 0.036f * s,
            sides = 5, u = 0.85f,
            dxTop = leanX, dzTop = leanZ,
        )

        val topX = cx + leanX
        val topY = baseY + trunkH
        val topZ = cz + leanZ

        when {
            isWillow -> {
                // Lush weeping willow: 1.22x fuller multi-lobe top crown + graceful tapering emerald curtain over water
                foliage.addFoliageCluster(topX, topY + 0.14f * s, topZ, 0.43f * s, 0.28f * s, 0.43f * s, sides = 6, uTop = 0.15f, uBot = 0.45f, angleOffset = h1, sweepU = true)
                foliage.addFoliageCluster(topX - dirX * 0.08f * s, topY + 0.24f * s, topZ - dirZ * 0.08f * s, 0.29f * s, 0.19f * s, 0.29f * s, sides = 6, uTop = 0.15f, uBot = 0.45f, angleOffset = h2 + 0.4f, sweepU = true)
                if (waterLen > 1e-4f) {
                    foliage.addFoliageCluster(topX + dirX * 0.16f * s, topY - 0.02f * s, topZ + dirZ * 0.16f * s, 0.34f * s, 0.25f * s, 0.34f * s, sides = 6, uTop = 0.45f, uBot = 0.72f, angleOffset = h2, sweepU = true)
                    // 4 delicate tapering willow curtain fronds cascading toward the canal
                    val perpX = -dirZ
                    val perpZ = dirX
                    for (i in -1..2) {
                        val shift = (i - 0.5f) * 0.12f
                        val fx = topX + dirX * 0.27f * s + perpX * shift * s
                        val fz = topZ + dirZ * 0.27f * s + perpZ * shift * s
                        foliage.addPrism(fx, topY - 0.50f * s, fz, 0.012f * s, topY + 0.06f * s, 0.072f * s, sides = 4, u = 0.72f, sweepU = true)
                    }
                } else {
                    // Symmetrical water-flanked willow: full weeping curtain cascading around all 4 sides
                    foliage.addFoliageCluster(topX, topY - 0.03f * s, topZ, 0.36f * s, 0.23f * s, 0.36f * s, sides = 6, uTop = 0.45f, uBot = 0.72f, angleOffset = h2, sweepU = true)
                    for ((dx, dz) in listOf(-1f to 0f, 1f to 0f, 0f to -1f, 0f to 1f)) {
                        val fx = topX + dx * 0.24f * s
                        val fz = topZ + dz * 0.24f * s
                        foliage.addPrism(fx, topY - 0.48f * s, fz, 0.012f * s, topY + 0.05f * s, 0.074f * s, sides = 4, u = 0.72f, sweepU = true)
                    }
                }
            }

            isCliffPine -> {
                // Layered Oriental cliff pine (迎客松)
                foliage.addFoliageCluster(topX, topY + 0.02f * s, topZ, 0.43f * s, 0.15f * s, 0.43f * s, sides = 6, uTop = 0.45f, uBot = 0.72f, angleOffset = h1, sweepU = true)
                foliage.addFoliageCluster(topX + 0.15f * s, topY + 0.23f * s, topZ - 0.08f * s, 0.32f * s, 0.14f * s, 0.32f * s, sides = 6, uTop = 0.15f, uBot = 0.45f, angleOffset = h2, sweepU = true)
                foliage.addFoliageCluster(topX - 0.06f * s, topY + 0.40f * s, topZ + 0.06f * s, 0.24f * s, 0.13f * s, 0.24f * s, sides = 6, uTop = 0.90f, uBot = 0.45f, angleOffset = h1 + 0.5f, sweepU = true)
            }

            else -> {
                // Sculpted courtyard / grove multi-lobe canopy with subtle blossom crown accent
                val scale = if (isGrove) 1.16f else 1.04f
                foliage.addFoliageCluster(topX, topY + 0.16f * s, topZ, 0.36f * s * scale, 0.29f * s * scale, 0.36f * s * scale, sides = 6, uTop = 0.15f, uBot = 0.45f, angleOffset = h1, sweepU = true)
                foliage.addFoliageCluster(topX + 0.19f * s, topY + 0.02f * s, topZ + 0.12f * s, 0.26f * s * scale, 0.21f * s * scale, 0.26f * s * scale, sides = 6, uTop = 0.45f, uBot = 0.72f, angleOffset = h2, sweepU = true)
                foliage.addFoliageCluster(topX - 0.17f * s, topY + 0.06f * s, topZ - 0.13f * s, 0.24f * s * scale, 0.20f * s * scale, 0.24f * s * scale, sides = 6, uTop = if (h1 > 0.55f) 0.90f else 0.15f, uBot = 0.45f, angleOffset = h1 + 1f, sweepU = true)
            }
        }
        return isWillow
    }
}
