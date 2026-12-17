package com.bykite.islecraft.islecore

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

object IsleAmbientMeshes {
    // Body and canopy share a transform. Feet pivot separately below the hem.
    fun walker(): List<BucketMeshData> {
        val s = IsleSpec.CELL_SIZE
        val cloth = BucketMeshBuilder(MaterialBucket.ROOF).apply {
            addPrism(0f, 0.085f*s, 0f, 0.081f*s, 0.226f*s, 0.052f*s, 8, 0.38f)
            addPrism(0f, 0.218f*s, 0f, 0.045f*s, 0.258f*s, 0.058f*s, 6, 0.64f)
        }
        val lacquer = BucketMeshBuilder(MaterialBucket.WOOD).apply {
            addPrism(0f, 0.236f*s, 0f, 0.046f*s, 0.319f*s, 0.054f*s, 7, 0.16f)
            addPrism(0f, 0.153f*s, 0f, 0.065f*s, 0.18f*s, 0.063f*s, 8, 0.42f)
            addPrism(0.062f*s, 0.15f*s, 0f, 0.008f*s, 0.46f*s, 0.006f*s, 5, 0.2f)
        }
        val silk = BucketMeshBuilder(MaterialBucket.GLOW).apply {
            val crown = Vec3(0.062f*s, 0.45f*s, 0f)
            fun tip(i: Int) = Vec3((0.062f + 0.202f*cos(i*PI.toFloat()/6))*s, 0.358f*s,
                0.202f*sin(i*PI.toFloat()/6)*s)
            for (i in 0 until 12) {
                val a = tip(i)
                val b = tip(i+1)
                addTri(crown, b, a, u = if (i%2 == 0) 0.64f else 0.87f)
                lacquer.addTri(crown + Vec3(0f, 0.005f*s, 0f), a, a + (b-a)*0.09f, u = 0.46f)
            }
        }
        val foot = BucketMeshBuilder(MaterialBucket.WOOD).apply {
            addCenteredBox(0f, -0.05f*s, 0f, 0.019f*s, 0.05f*s, 0.023f*s, u = 0.14f)
        }.build()
        return listOf(cloth.build(), lacquer.build(), silk.build(), foot, foot)
    }

    fun wake(): BucketMeshData {
        val s = IsleSpec.CELL_SIZE
        return BucketMeshBuilder(MaterialBucket.WATER).apply {
            for (side in listOf(-1f, 1f)) for (i in 0..2) {
                fun p(x: Float, z: Float) = Vec3(side*(x+0.035f*i)*s, 0.021f*s, (z-0.114f*i)*s)
                addQuad(p(0.092f, 0.14f), p(0.13f, 0.08f), p(0.18f, -0.12f), p(0.124f, 0.046f), u = 0.86f)
            }
        }.build()
    }

    // A 2x2 patch gives the shoal turning room beyond the reach of the quay walls.
    fun pond(grid: IsleGrid): Moor? {
        for (z in grid.depth - 2 downTo 0) for (x in 0 until grid.width - 1) {
            if ((0..3).all { i ->
                val a = x + i % 2
                val b = z + i / 2
                grid.get(a,0,b) == CellType.WATER && grid.get(a,1,b) == CellType.EMPTY
            }) return Moor(x,z)
        }
        return null
    }

    fun koi(): BucketMeshData = BucketMeshBuilder(MaterialBucket.GLOW).apply {
        val s = IsleSpec.CELL_SIZE
        for (i in 0..2) {
            val x = 0.31f + 0.145f*i
            val z = if (i == 1) 0.27f else -0.18f*i
            fun p(w: Float, d: Float, h: Float = 0f) = Vec3((x+w)*s, h*s, (z+d)*s)
            val head = p(0f, 0.15f)
            val back = p(0f, 0.04f, 0.023f)
            val tail = p(-0.025f, -0.11f)
            for (side in listOf(-1f, 1f)) {
                val flank = p(side*0.049f, 0.048f)
                addTri(head, flank, back, u = if (i == 1) 0.34f else 0.88f)
                addTri(back, flank, tail, u = if (i == 0) 0.34f else 0.63f)
                addTri(tail, p(-0.035f, -0.149f), p(side*0.054f-0.037f, -0.19f), u = 0.88f)
                addTri(flank, p(side*0.087f, -0.027f), p(0f, -0.017f), u = 0.34f)
            }
        }
    }.build()

    fun streetLighting(grid: IsleGrid): Pair<BucketMeshData, BucketMeshData> {
        val shade = BucketMeshBuilder(MaterialBucket.ROCK)
        val light = BucketMeshBuilder(MaterialBucket.GLOW)
        val s = IsleSpec.CELL_SIZE
        for (z in 0 until grid.depth) for (x in 0 until grid.width) {
            if (grid.get(x,1,z) != CellType.EMPTY) continue
            val ground = grid.get(x,0,z)
            if (ground == CellType.TREE) {
                fun root(w: Float, d: Float) = Vec3((x-4.5f+w)*s, 0.394f*s, (z-4.5f+d)*s)
                shade.addTexturedQuad(root(-0.35f,-0.34f), root(0.35f,-0.34f), root(0.35f,0.34f), root(-0.35f,0.34f),
                    0f,0f, 1f,0f, 1f,1f, 0f,1f)
            }
            if (ground == CellType.WATER && grid.canal != null) {
                val at = Moor(x,z)
                if (at in grid.canal.bridges) {
                    val alongX = Waterways.alongX(grid, at) == true
                    fun span(w: Float, d: Float) = Vec3((x-4.5f+if (alongX) w else d)*s,
                        0.396f*s, (z-4.5f+if (alongX) d else w)*s)
                    shade.addTexturedQuad(span(-0.41f,-0.46f), span(0.41f,-0.46f), span(0.41f,0.46f), span(-0.41f,0.46f),
                        0.37f,0f, 0.63f,0f, 0.63f,1f, 0.37f,1f)
                }
                for ((dx,dz) in listOf(1 to 0, -1 to 0, 0 to 1, 0 to -1)) {
                    val bank = grid.get(x+dx,0,z+dz)
                    if (bank == CellType.WATER || bank == CellType.EMPTY) continue
                    fun edge(w: Float, d: Float) = Vec3((x-4.5f+dx*d+dz*w)*s, 0.395f*s, (z-4.5f+dz*d-dx*w)*s)
                    shade.addTexturedQuad(edge(-0.49f,0.14f), edge(0.49f,0.14f), edge(0.49f,0.4f), edge(-0.49f,0.4f),
                        0.34f,0f, 0.66f,0f, 0.66f,0.40f, 0.34f,0.40f)
                }
            }
            if (ground != CellType.STONE) continue
            for ((dx,dz) in listOf(1 to 0, -1 to 0, 0 to 1, 0 to -1)) {
                val near = grid.get(x+dx,0,z+dz)
                if (near == CellType.STONE || near == CellType.WATER || near == CellType.EMPTY) continue
                fun p(w: Float, d: Float, h: Float) = Vec3((x-4.5f+dx*d+dz*w)*s, h*s, (z-4.5f+dz*d-dx*w)*s)
                // Use only the inner half of a soft radial mask against the footprint.
                shade.addTexturedQuad(p(-0.50f,-0.22f,0.545f), p(0.50f,-0.22f,0.545f),
                    p(0.50f,0.50f,0.545f), p(-0.50f,0.50f,0.545f),
                    0.32f,0f, 0.68f,0f, 0.68f,0.51f, 0.32f,0.51f)
                if (near != CellType.HOUSE) continue
                light.addTexturedQuad(p(-0.50f,-0.41f,0.552f), p(0.50f,-0.41f,0.552f),
                    p(0.50f,0.50f,0.552f), p(-0.50f,0.50f,0.552f),
                    0f,0f, 1f,0f, 1f,0.59f, 0f,0.59f)
                light.addTexturedQuad(p(-0.44f,0.48f,0.32f), p(0.44f,0.48f,0.32f),
                    p(0.44f,0.48f,1.02f), p(-0.44f,0.48f,1.02f),
                    0f,0f, 1f,0f, 1f,1f, 0f,1f)
            }
        }
        return shade.build() to light.build()
    }

    fun sheen(grid: IsleGrid): BucketMeshData {
        val s = IsleSpec.CELL_SIZE
        val water = BucketMeshBuilder(MaterialBucket.WATER)
        for (z in 0 until grid.depth) for (x in 0 until grid.width) {
            if (grid.get(x, 0, z) != CellType.WATER) continue
            for (i in 0..4) {
                val phase = x * 16.32f + z * 43.13f + i * 1.93f
                val cx = x - 4.5f + 0.252f*sin(phase)
                val cz = z - 4.5f + (i-2)*0.156f + 0.062f*cos(phase)
                val length = 0.085f + 0.046f*cos(phase*3f)
                fun p(a: Float, b: Float) = Vec3((cx+a*length)*s, 0.401f*s, (cz+b*0.012f)*s)
                water.addQuad(p(-1f,0f), p(0.2f,1f), p(1f,-0.4f), p(0f,-0.5f),
                    u = if (i == 2 || i == 3) 0.85f else 0.13f)
            }
        }
        return water.build()
    }

    fun lanternHandle(): BucketMeshData {
        val s = IsleSpec.CELL_SIZE
        return BucketMeshBuilder(MaterialBucket.GLOW).apply {
            addPrism(0f, -0.16f*s, 0f, 0.025f*s, 0f, 0.13f*s, 6, 0.2f)
            addPrism(0f, 0f, 0f, 0.13f*s, 0.16f*s, 0.025f*s, 6, 0.4f)
        }.build()
    }

    fun strokePreview(
        points: Set<Moor>, alongX: Boolean? = null, level: Int = 0, route: List<Moor> = emptyList(),
    ): BucketMeshData {
        val s = IsleSpec.CELL_SIZE
        val mesh = BucketMeshBuilder(MaterialBucket.GLOW)
        for (at in route) {
            mesh.addPrism((at.x - 4.5f)*s, 0.409f*s, (at.z - 4.5f)*s, 0.046f*s, 0.427f*s, 0.038f*s, 6, 0.2f)
        }
        for (at in points) {
            val x = (at.x - 4.5f) * s
            val z = (at.z - 4.5f) * s
            if (alongX == null) {
                mesh.addPrism(x, 0.62f*s, z, 0.16f*s, 0.67f*s, 0.13f*s, 8)
                continue
            }
            fun rail(t: Float, side: Float, h: Float): Vec3 {
                val y = (0.64f + h + Waterways.rise(level) * (1f - t*t)) * s
                return if (alongX) Vec3(x + t*0.6f*s, y, z + side*s) else Vec3(x + side*s, y, z + t*0.6f*s)
            }
            for (side in listOf(-0.24f, 0.24f)) for (i in -3..2) {
                val a = i / 3f
                val b = (i + 1) / 3f
                mesh.addQuad(rail(a, side, 0f), rail(b, side, 0f), rail(b, side, 0.06f), rail(a, side, 0.06f))
            }
        }
        return mesh.build()
    }

    fun buildCursorBeaconMesh(cellSize: Float = IsleSpec.CELL_SIZE): BucketMeshData {
        val mesh = BucketMeshBuilder(MaterialBucket.GLOW)
        val half = 0.52f * cellSize
        val wire = 0.028f * cellSize
        val r = half - wire
        for (a in listOf(-r, r)) for (b in listOf(-r, r)) {
            mesh.addCenteredBox(a, half, b, wire, half, wire)
            mesh.addCenteredBox(0f, half + a, b, r - wire, wire, wire)
            mesh.addCenteredBox(b, half + a, 0f, wire, wire, r - wire)
        }
        return mesh.build()
    }

    /**
     * Tall glowing golden beacon spire + floating octahedron chevron rendered with depth-test disabled
     * so first-bridge and focus cues soar cleanly above rooftops in HERO_ISO view.
     */
    fun buildCursorSpireMesh(cellSize: Float = IsleSpec.CELL_SIZE): BucketMeshData {
        val mesh = BucketMeshBuilder(MaterialBucket.GLOW)
        val s = cellSize
        // Ground target ring around the target cell
        val ringRIn = 0.30f * s
        val ringROut = 0.44f * s
        val segs = 12
        for (i in 0 until segs) {
            val a0 = (i.toFloat() / segs) * 2f * PI.toFloat()
            val a1 = ((i + 1).toFloat() / segs) * 2f * PI.toFloat()
            val c0 = cos(a0); val s0 = sin(a0)
            val c1 = cos(a1); val s1 = sin(a1)
            mesh.addQuad(
                Vec3(ringRIn * c0, 0.14f * s, ringRIn * s0),
                Vec3(ringROut * c0, 0.14f * s, ringROut * s0),
                Vec3(ringROut * c1, 0.14f * s, ringROut * s1),
                Vec3(ringRIn * c1, 0.14f * s, ringRIn * s1),
            )
        }
        // Bold luminous pillar rising above L2/L3 courtyard roofs without crowding the top plaque
        mesh.addPrism(0f, 0.14f * s, 0f, 0.088f * s, 2.42f * s, 0.042f * s, sides = 4, u = 0.5f, capTop = false)
        // Floating downward-pointing golden octahedron chevron cleanly beneath the top plaque
        val tipY = 2.52f * s
        val midY = 2.86f * s
        val topY = 3.14f * s
        val r = 0.28f * s
        mesh.addPrism(0f, tipY, 0f, 0.008f * s, midY, r, sides = 4, u = 0.5f, capTop = false, capBottom = false)
        mesh.addPrism(0f, midY, 0f, r, topY, 0.008f * s, sides = 4, u = 0.5f, capTop = false, capBottom = false)
        return mesh.build()
    }

    /**
     * Legacy outer cloud ring preserved for unit compatibility.
     */
    fun buildCloudRingMesh(cellSize: Float = IsleSpec.CELL_SIZE): BucketMeshData {
        val mesh = BucketMeshBuilder(MaterialBucket.WALL)
        repeat(2) { band ->
            var previous: List<Vec3>? = null
            for (i in 0..20) {
                val t = i / 20f
                val angle = band * PI.toFloat() + (t - 0.5f) * 1.22f
                val y = -1.62f - band * 0.42f + 0.09f * sin(8f * t)
                val width = 0.05f + sin(PI.toFloat() * t) * (0.36f + 0.08f * cos(18f * t))
                fun point(dr: Float, dy: Float): Vec3 {
                    val radius = (6.75f + dr * width) * cellSize
                    return Vec3(radius * cos(angle), (y + dy * width) * cellSize, radius * sin(angle))
                }
                val ring = listOf(point(1f, 0f), point(0f, 0.52f), point(-1f, 0f), point(0f, -0.45f))
                val prev = previous
                if (prev == null) mesh.addQuad(ring[3], ring[2], ring[1], ring[0])
                else for (j in ring.indices) {
                    val k = (j + 1) % 4
                    mesh.addQuad(prev[j], prev[k], ring[k], ring[j])
                }
                if (i == 20) mesh.addQuad(ring[0], ring[1], ring[2], ring[3])
                previous = ring
            }
        }
        return mesh.build()
    }

    /**
     * Tight, feathery Oriental mist ribbons hugging the lower floating rock spire (r = 3.5s..4.9s)
     * with full 2D (0..1, 0..1) UV coordinates for alpha-feathered mist texture blending.
     */
    fun buildMistRibbonMesh(cellSize: Float = IsleSpec.CELL_SIZE): BucketMeshData {
        val mesh = BucketMeshBuilder(MaterialBucket.WALL)
        val s = cellSize
        val bands = arrayOf(
            Triple(0.0f, -1.20f, 4.35f),
            Triple(2.85f, -1.78f, 3.85f),
        )
        for ((angleOffset, baseY, baseRadius) in bands) {
            val steps = 18
            var prevIn: Vec3? = null
            var prevOut: Vec3? = null
            var prevU = 0f
            for (i in 0..steps) {
                val u = i.toFloat() / steps
                val envelope = sin(PI.toFloat() * u)
                val angle = angleOffset + (u - 0.5f) * 1.95f
                val y = (baseY + 0.16f * sin(u * 5.2f)) * s
                val halfBand = (0.14f + 0.42f * envelope) * s
                val rIn = (baseRadius * s - halfBand).coerceAtLeast(2.4f * s)
                val rOut = baseRadius * s + halfBand
                val pIn = Vec3(rIn * cos(angle), y - 0.04f * s * envelope, rIn * sin(angle))
                val pOut = Vec3(rOut * cos(angle), y + 0.04f * s * envelope, rOut * sin(angle))
                if (prevIn != null && prevOut != null) {
                    mesh.addTexturedQuad(
                        prevIn, prevOut, pOut, pIn,
                        prevU, 0.02f, prevU, 0.98f, u, 0.98f, u, 0.02f,
                    )
                }
                prevIn = pIn
                prevOut = pOut
                prevU = u
            }
        }
        return mesh.build()
    }

    /**
     * Five delicate miniature Kongming sky lanterns distributed across 5 distinct height bands
     * with vertical V-gradient UVs (flame gold at base -> vermilion silk dome at top).
     */
    fun buildSkyLanternsMesh(cellSize: Float = IsleSpec.CELL_SIZE): BucketMeshData {
        val mesh = BucketMeshBuilder(MaterialBucket.GLOW)
        val s = cellSize
        repeat(5) { i ->
            val angle = 0.45f + i * 1.32f
            val radius = (3.45f - 0.34f * i) * s
            val x = radius * cos(angle)
            val z = radius * sin(angle)
            val y = (4.28f + 0.65f * i) * s
            // Graceful 58% miniature lantern proportions (sweeps V 0.04..0.96 for silk gradient texture)
            mesh.addFrustum(x, y, z, 0.068f * s, 0.068f * s, y + 0.165f * s, 0.118f * s, 0.118f * s, u = 0.74f, capTop = false)
            mesh.addFrustum(x, y + 0.165f * s, z, 0.118f * s, 0.118f * s, y + 0.225f * s, 0.076f * s, 0.076f * s, u = 0.40f, capBottom = false)
            // Bamboo fuel ring + tiny golden flame core
            mesh.addCenteredBox(x, y - 0.012f * s, z, 0.070f * s, 0.012f * s, 0.070f * s, u = 0.12f)
            mesh.addPrism(x, y - 0.062f * s, z, 0.022f * s, y - 0.018f * s, 0.010f * s, sides = 5, u = 0.30f)
        }
        return mesh.build()
    }

    /**
     * Flat 12-segment annular lotus ripple ring (0 ms tactile spatial feedback on voxel placement,
     * zero scene-root shaking for XR vestibular comfort).
     */
    fun buildImpactRippleMesh(cellSize: Float = IsleSpec.CELL_SIZE): BucketMeshData {
        val mesh = BucketMeshBuilder(MaterialBucket.GLOW)
        val s = cellSize
        val sides = 12
        val rInner = 0.18f * s
        val rOuter = 0.62f * s
        val y = 0.02f * s
        for (i in 0 until sides) {
            val a0 = (i.toFloat() / sides) * (2f * PI.toFloat())
            val a1 = ((i + 1).toFloat() / sides) * (2f * PI.toFloat())
            val in0 = Vec3(cos(a0) * rInner, y, sin(a0) * rInner)
            val out0 = Vec3(cos(a0) * rOuter, y, sin(a0) * rOuter)
            val out1 = Vec3(cos(a1) * rOuter, y, sin(a1) * rOuter)
            val in1 = Vec3(cos(a1) * rInner, y, sin(a1) * rInner)
            mesh.addTexturedQuad(in0, out0, out1, in1, 0.05f, 0.05f, 0.95f, 0.05f, 0.95f, 0.95f, 0.05f, 0.95f)
        }
        return mesh.build()
    }

    /**
     * Warm night-mode crossed halo glow cards hovering softly over courtyard & bridge lantern clusters.
     */
    fun buildLanternHaloMesh(cellSize: Float = IsleSpec.CELL_SIZE): BucketMeshData {
        val mesh = BucketMeshBuilder(MaterialBucket.GLOW)
        val s = cellSize
        val anchors = arrayOf(
            Vec3(-0.35f * s, 1.05f * s, -0.35f * s),
            Vec3(0.45f * s, 0.95f * s, 0.55f * s),
            Vec3(-1.10f * s, 1.65f * s, -0.90f * s),
            Vec3(1.15f * s, 1.55f * s, 0.95f * s),
            Vec3(0.0f, 2.25f * s, 0.0f),
        )
        val hr = 0.55f * s
        for (c in anchors) {
            // Vertical X-aligned quad
            mesh.addTexturedQuad(
                Vec3(c.x - hr, c.y - hr, c.z),
                Vec3(c.x + hr, c.y - hr, c.z),
                Vec3(c.x + hr, c.y + hr, c.z),
                Vec3(c.x - hr, c.y + hr, c.z),
                0.02f, 0.02f, 0.98f, 0.02f, 0.98f, 0.98f, 0.02f, 0.98f,
            )
            // Vertical Z-aligned quad
            mesh.addTexturedQuad(
                Vec3(c.x, c.y - hr, c.z - hr),
                Vec3(c.x, c.y - hr, c.z + hr),
                Vec3(c.x, c.y + hr, c.z + hr),
                Vec3(c.x, c.y + hr, c.z - hr),
                0.02f, 0.02f, 0.98f, 0.02f, 0.98f, 0.98f, 0.02f, 0.98f,
            )
        }
        return mesh.build()
    }

    /**
     * 16 tiny floating diamond motes orbiting above the roofs: spring peach petals by day,
     * warm golden fireflies at night (32 triangles total).
     */
    fun buildPetalsFirefliesMesh(cellSize: Float = IsleSpec.CELL_SIZE): BucketMeshData {
        val mesh = BucketMeshBuilder(MaterialBucket.GLOW)
        val s = cellSize
        val count = 16
        val rCard = 0.068f * s
        for (i in 0 until count) {
            val angle = i * 2.39996f // golden angle spiral distribution
            val radius = (1.65f + (i % 5) * 0.58f) * s
            val y = (0.75f + (i % 4) * 0.62f + 0.18f * sin(i * 1.7f)) * s
            val cx = cos(angle) * radius
            val cz = sin(angle) * radius
            val nx = -sin(angle) * rCard
            val nz = cos(angle) * rCard
            val p0 = Vec3(cx - nx, y - rCard * 0.6f, cz - nz)
            val p1 = Vec3(cx + nx, y - rCard * 0.2f, cz + nz)
            val p2 = Vec3(cx + nx * 0.7f, y + rCard * 0.8f, cz + nz * 0.7f)
            val p3 = Vec3(cx - nx * 0.7f, y + rCard * 0.4f, cz - nz * 0.7f)
            mesh.addTexturedQuad(p0, p1, p2, p3, 0.05f, 0.05f, 0.95f, 0.05f, 0.95f, 0.95f, 0.05f, 0.95f)
        }
        return mesh.build()
    }

    /**
     * Sleek jade architectural cross-section frame ringing the active cutaway plane.
     */
    fun buildCutawayRingMesh(cellSize: Float = IsleSpec.CELL_SIZE): BucketMeshData {
        val mesh = BucketMeshBuilder(MaterialBucket.GLOW)
        val s = cellSize
        val half = 5.15f * s
        val thick = 0.055f * s
        val hy = 0.022f * s
        mesh.addCenteredBox(0f, 0f, -half, half + thick, hy, thick, u = 0.5f)
        mesh.addCenteredBox(0f, 0f, half, half + thick, hy, thick, u = 0.5f)
        mesh.addCenteredBox(-half, 0f, 0f, thick, hy, half - thick, u = 0.5f)
        mesh.addCenteredBox(half, 0f, 0f, thick, hy, half - thick, u = 0.5f)
        return mesh.build()
    }

    /**
     * Translucent 10x10 construction plane sheet with exact (0..1, 0..1) UV coordinates
     * so tapping directly in 3D space shows crisp grid alignment on the active layer.
     */
    fun buildLayerGridSheetMesh(cellSize: Float = IsleSpec.CELL_SIZE): BucketMeshData {
        val mesh = BucketMeshBuilder(MaterialBucket.GLOW)
        val half = 5.0f * cellSize
        val y = 0.015f * cellSize
        mesh.addTexturedQuad(
            Vec3(-half, y, half),
            Vec3(half, y, half),
            Vec3(half, y, -half),
            Vec3(-half, y, -half),
            0f, 0f, 1f, 0f, 1f, 1f, 0f, 1f,
        )
        return mesh.build()
    }
}
