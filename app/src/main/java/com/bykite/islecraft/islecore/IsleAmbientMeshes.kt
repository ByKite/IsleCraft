package com.bykite.islecraft.islecore

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

object IsleAmbientMeshes {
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
