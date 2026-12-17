package com.bykite.islecraft.islecore

import kotlin.math.*

/**
 * Lightweight primitive vector and per-bucket mesh builder with exact CCW outward face normals
 * and 2D band-aware UV coordinates for procedural PBR texture atlases (4 U-bands x full V height).
 */
data class Vec3(val x: Float, val y: Float, val z: Float) {
    operator fun plus(o: Vec3) = Vec3(x + o.x, y + o.y, z + o.z)
    operator fun minus(o: Vec3) = Vec3(x - o.x, y - o.y, z - o.z)
    operator fun times(s: Float) = Vec3(x * s, y * s, z * s)
    fun cross(o: Vec3) = Vec3(
        y * o.z - z * o.y,
        z * o.x - x * o.z,
        x * o.y - y * o.x,
    )
    fun length(): Float = sqrt(x * x + y * y + z * z)
    fun normalized(): Vec3 {
        val len = length()
        return if (len > 1e-7f) Vec3(x / len, y / len, z / len) else Vec3(0f, 1f, 0f)
    }
}

private class FloatBuffer(initialCapacity: Int = 1024) {
    private var data = FloatArray(initialCapacity)
    var size = 0
        private set

    fun add(v: Float) {
        if (size == data.size) data = data.copyOf(data.size * 2)
        data[size++] = v
    }

    fun add3(a: Float, b: Float, c: Float) {
        if (size + 3 > data.size) data = data.copyOf(max(data.size * 2, size + 3))
        data[size] = a
        data[size + 1] = b
        data[size + 2] = c
        size += 3
    }

    fun add2(a: Float, b: Float) {
        if (size + 2 > data.size) data = data.copyOf(max(data.size * 2, size + 2))
        data[size] = a
        data[size + 1] = b
        size += 2
    }

    fun toFloatArray(): FloatArray = data.copyOf(size)
}

private class IntBuffer(initialCapacity: Int = 1024) {
    private var data = IntArray(initialCapacity)
    var size = 0
        private set

    fun add3(a: Int, b: Int, c: Int) {
        if (size + 3 > data.size) data = data.copyOf(max(data.size * 2, size + 3))
        data[size] = a
        data[size + 1] = b
        data[size + 2] = c
        size += 3
    }

    fun toIntArray(): IntArray = data.copyOf(size)
}

internal class BucketMeshBuilder(val bucket: MaterialBucket) {
    companion object {
        const val FACE_TOP = 1 shl 0
        const val FACE_BOTTOM = 1 shl 1
        const val FACE_FRONT = 1 shl 2  // +Z
        const val FACE_BACK = 1 shl 3   // -Z
        const val FACE_RIGHT = 1 shl 4  // +X
        const val FACE_LEFT = 1 shl 5   // -X
        const val FACE_ALL = FACE_TOP or FACE_BOTTOM or FACE_FRONT or FACE_BACK or FACE_RIGHT or FACE_LEFT

        private const val BAND_MARGIN = 0.015f

        fun bandMinU(bandU: Float): Float {
            val band = (bandU * 4f).toInt().coerceIn(0, 3)
            return band * 0.25f + BAND_MARGIN
        }

        fun bandMaxU(bandU: Float): Float {
            val band = (bandU * 4f).toInt().coerceIn(0, 3)
            return (band + 1) * 0.25f - BAND_MARGIN
        }
    }

    private val pos = FloatBuffer(2048)
    private val norm = FloatBuffer(2048)
    private val uv = FloatBuffer(1536)
    private val idx = IntBuffer(2048)
    private var vertexCount = 0

    private fun pushVertex(p: Vec3, n: Vec3, u: Float, v: Float): Int {
        pos.add3(p.x, p.y, p.z)
        norm.add3(n.x, n.y, n.z)
        uv.add2(u, v)
        return vertexCount++
    }

    /**
     * Emits a flat-shaded CCW triangle with exact unit outward normal and uniform UV.
     */
    fun addTri(a: Vec3, b: Vec3, c: Vec3, u: Float = 0.5f, v: Float = 0.5f) {
        addTexturedTri(a, b, c, u, v, u, v, u, v)
    }

    /**
     * Emits a flat-shaded CCW triangle with per-vertex 2D UV coordinates.
     */
    fun addTexturedTri(
        a: Vec3, b: Vec3, c: Vec3,
        u0: Float, v0: Float,
        u1: Float, v1: Float,
        u2: Float, v2: Float,
    ) {
        val cross = (b - a).cross(c - a)
        val len = cross.length()
        if (len < 1e-9f || len.isNaN() || len.isInfinite()) return
        val n = Vec3(cross.x / len, cross.y / len, cross.z / len)
        val i0 = pushVertex(a, n, u0, v0)
        val i1 = pushVertex(b, n, u1, v1)
        val i2 = pushVertex(c, n, u2, v2)
        idx.add3(i0, i1, i2)
    }

    /**
     * Emits a flat-shaded CCW quad split into two triangles with uniform UV.
     */
    fun addQuad(a: Vec3, b: Vec3, c: Vec3, d: Vec3, u: Float = 0.5f, v: Float = 0.5f) {
        addTexturedQuad(a, b, c, d, u, v, u, v, u, v, u, v)
    }

    /**
     * Emits a flat-shaded CCW quad with per-vertex 2D UV coordinates.
     */
    fun addTexturedQuad(
        a: Vec3, b: Vec3, c: Vec3, d: Vec3,
        u0: Float, v0: Float,
        u1: Float, v1: Float,
        u2: Float, v2: Float,
        u3: Float, v3: Float,
    ) {
        val cross = (b - a).cross(c - a)
        val len = cross.length()
        if (len < 1e-9f || len.isNaN() || len.isInfinite()) {
            addTexturedTri(a, c, d, u0, v0, u2, v2, u3, v3)
            return
        }
        val n = Vec3(cross.x / len, cross.y / len, cross.z / len)
        val i0 = pushVertex(a, n, u0, v0)
        val i1 = pushVertex(b, n, u1, v1)
        val i2 = pushVertex(c, n, u2, v2)
        val i3 = pushVertex(d, n, u3, v3)
        idx.add3(i0, i1, i2)
        idx.add3(i0, i2, i3)
    }

    /**
     * Emits a quad mapped inside the 1/4 horizontal atlas band of [bandU], sweeping V from [vBot] to [vTop]
     * for baked vertical ambient occlusion and surface texture detail. When [sweepU] is true, U also spans
     * the safe interior of the band for full 2D procedural texture mapping (bricks, tiles, plaster, caustics).
     */
    fun addBandQuad(
        a: Vec3, b: Vec3, c: Vec3, d: Vec3,
        bandU: Float,
        vBot: Float = 0.04f,
        vTop: Float = 0.96f,
        sweepU: Boolean = true,
    ) {
        val uL = if (sweepU) bandMinU(bandU) else bandU
        val uR = if (sweepU) bandMaxU(bandU) else bandU
        addTexturedQuad(a, b, c, d, uL, vBot, uR, vBot, uR, vTop, uL, vTop)
    }

    /**
     * Axis-aligned box with selectable shade U coordinate, 6-bit face culling mask,
     * vertical V-sweep for baked AO, and optional full 2D U-band sweep.
     */
    fun addBox(
        x0: Float, y0: Float, z0: Float,
        x1: Float, y1: Float, z1: Float,
        u: Float = 0.5f,
        topU: Float = u,
        includeTop: Boolean = true,
        includeBottom: Boolean = true,
        sweepU: Boolean = false,
        faceMask: Int = FACE_ALL,
    ) {
        val p000 = Vec3(x0, y0, z0)
        val p100 = Vec3(x1, y0, z0)
        val p101 = Vec3(x1, y0, z1)
        val p001 = Vec3(x0, y0, z1)
        val p010 = Vec3(x0, y1, z0)
        val p110 = Vec3(x1, y1, z0)
        val p111 = Vec3(x1, y1, z1)
        val p011 = Vec3(x0, y1, z1)

        if (includeTop && (faceMask and FACE_TOP) != 0) {
            addBandQuad(p011, p111, p110, p010, topU, vBot = 0.06f, vTop = 0.94f, sweepU = sweepU)
        }
        if (includeBottom && (faceMask and FACE_BOTTOM) != 0) {
            addBandQuad(p000, p100, p101, p001, u, vBot = 0.06f, vTop = 0.94f, sweepU = sweepU)
        }
        // +Z front (bottom -> top sweeps V 0.04..0.96)
        if ((faceMask and FACE_FRONT) != 0) {
            addBandQuad(p001, p101, p111, p011, u, vBot = 0.04f, vTop = 0.96f, sweepU = sweepU)
        }
        // -Z back
        if ((faceMask and FACE_BACK) != 0) {
            addBandQuad(p100, p000, p010, p110, u, vBot = 0.04f, vTop = 0.96f, sweepU = sweepU)
        }
        // +X right
        if ((faceMask and FACE_RIGHT) != 0) {
            addBandQuad(p101, p100, p110, p111, u, vBot = 0.04f, vTop = 0.96f, sweepU = sweepU)
        }
        // -X left
        if ((faceMask and FACE_LEFT) != 0) {
            addBandQuad(p000, p001, p011, p010, u, vBot = 0.04f, vTop = 0.96f, sweepU = sweepU)
        }
    }

    /**
     * Convenience centered box.
     */
    fun addCenteredBox(
        cx: Float, cy: Float, cz: Float,
        hx: Float, hy: Float, hz: Float,
        u: Float = 0.5f,
        topU: Float = u,
        includeTop: Boolean = true,
        includeBottom: Boolean = true,
        sweepU: Boolean = false,
        faceMask: Int = FACE_ALL,
    ) = addBox(
        cx - hx, cy - hy, cz - hz,
        cx + hx, cy + hy, cz + hz,
        u = u, topU = topU, includeTop = includeTop, includeBottom = includeBottom,
        sweepU = sweepU, faceMask = faceMask,
    )

    /**
     * Tapered rectangular frustum with vertical V gradient and optional 2D U sweep.
     */
    fun addFrustum(
        cx: Float, y0: Float, cz: Float,
        hx0: Float, hz0: Float,
        y1: Float,
        hx1: Float, hz1: Float,
        u: Float = 0.5f,
        topU: Float = u,
        capTop: Boolean = true,
        capBottom: Boolean = true,
        dxTop: Float = 0f,
        dzTop: Float = 0f,
        sweepU: Boolean = false,
    ) {
        val b0 = Vec3(cx - hx0, y0, cz - hz0)
        val b1 = Vec3(cx + hx0, y0, cz - hz0)
        val b2 = Vec3(cx + hx0, y0, cz + hz0)
        val b3 = Vec3(cx - hx0, y0, cz + hz0)

        val tx = cx + dxTop
        val tz = cz + dzTop
        val t0 = Vec3(tx - hx1, y1, tz - hz1)
        val t1 = Vec3(tx + hx1, y1, tz - hz1)
        val t2 = Vec3(tx + hx1, y1, tz + hz1)
        val t3 = Vec3(tx - hx1, y1, tz + hz1)

        // +Z, -Z, +X, -X
        addBandQuad(b3, b2, t2, t3, u, vBot = 0.04f, vTop = 0.96f, sweepU = sweepU)
        addBandQuad(b1, b0, t0, t1, u, vBot = 0.04f, vTop = 0.96f, sweepU = sweepU)
        addBandQuad(b2, b1, t1, t2, u, vBot = 0.04f, vTop = 0.96f, sweepU = sweepU)
        addBandQuad(b0, b3, t3, t0, u, vBot = 0.04f, vTop = 0.96f, sweepU = sweepU)
        if (capTop && hx1 > 1e-6f && hz1 > 1e-6f) {
            addBandQuad(t3, t2, t1, t0, topU, vBot = 0.06f, vTop = 0.94f, sweepU = sweepU)
        }
        if (capBottom && hx0 > 1e-6f && hz0 > 1e-6f) {
            addBandQuad(b0, b1, b2, b3, u, vBot = 0.06f, vTop = 0.94f, sweepU = sweepU)
        }
    }

    /**
     * Tapered N-sided prism/cylinder/cone with vertical V gradient and optional 2D U sweep.
     */
    fun addPrism(
        cx: Float, y0: Float, cz: Float,
        r0: Float,
        y1: Float,
        r1: Float,
        sides: Int = 6,
        u: Float = 0.5f,
        capTop: Boolean = true,
        capBottom: Boolean = true,
        angleOffset: Float = 0f,
        dxTop: Float = 0f,
        dzTop: Float = 0f,
        sweepU: Boolean = false,
    ) {
        val bot = Array(sides) { i ->
            val a = angleOffset + (i.toFloat() / sides) * (2f * PI.toFloat())
            Vec3(cx + cos(a) * r0, y0, cz + sin(a) * r0)
        }
        val top = Array(sides) { i ->
            val a = angleOffset + (i.toFloat() / sides) * (2f * PI.toFloat())
            Vec3(cx + dxTop + cos(a) * r1, y1, cz + dzTop + sin(a) * r1)
        }
        val uMin = if (sweepU) bandMinU(u) else u
        val uMax = if (sweepU) bandMaxU(u) else u
        val uMid = (uMin + uMax) * 0.5f
        for (i in 0 until sides) {
            val j = (i + 1) % sides
            val t0 = if (sweepU) uMin + (uMax - uMin) * (i.toFloat() / sides) else u
            val t1 = if (sweepU) uMin + (uMax - uMin) * ((i + 1).toFloat() / sides) else u
            if (r1 <= 1e-6f) {
                addTexturedTri(bot[j], bot[i], Vec3(cx + dxTop, y1, cz + dzTop), t1, 0.05f, t0, 0.05f, uMid, 0.95f)
            } else if (r0 <= 1e-6f) {
                addTexturedTri(Vec3(cx, y0, cz), top[i], top[j], uMid, 0.05f, t0, 0.95f, t1, 0.95f)
            } else {
                addTexturedQuad(bot[j], bot[i], top[i], top[j], t1, 0.04f, t0, 0.04f, t0, 0.96f, t1, 0.96f)
            }
        }
        if (capTop && r1 > 1e-6f) {
            val tc = Vec3(cx + dxTop, y1, cz + dzTop)
            for (i in 0 until sides) {
                val j = (i + 1) % sides
                addTexturedTri(tc, top[j], top[i], uMid, 0.5f, uMax, 0.9f, uMin, 0.9f)
            }
        }
        if (capBottom && r0 > 1e-6f) {
            val bc = Vec3(cx, y0, cz)
            for (i in 0 until sides) {
                val j = (i + 1) % sides
                addTexturedTri(bc, bot[i], bot[j], uMid, 0.5f, uMin, 0.1f, uMax, 0.1f)
            }
        }
    }

    /**
     * Sculpted low-poly faceted dome / foliage puff with radial-vertical V shading.
     */
    fun addFoliageCluster(
        cx: Float, cy: Float, cz: Float,
        rx: Float, ry: Float, rz: Float,
        sides: Int = 6,
        uTop: Float = 0.16f,
        uBot: Float = 0.56f,
        angleOffset: Float = 0f,
        sweepU: Boolean = false,
    ) {
        val topApex = Vec3(cx, cy + ry, cz)
        val botApex = Vec3(cx, cy - ry * 0.72f, cz)
        val midY = cy + ry * 0.08f
        val ring = Array(sides) { i ->
            val a = angleOffset + (i.toFloat() / sides) * (2f * PI.toFloat())
            val wobble = 0.90f + 0.16f * sin(a * 3f + cx * 17f)
            Vec3(cx + cos(a) * rx * wobble, midY, cz + sin(a) * rz * wobble)
        }
        val uTopMin = if (sweepU) bandMinU(uTop) else uTop
        val uTopMax = if (sweepU) bandMaxU(uTop) else uTop
        val uBotMin = if (sweepU) bandMinU(uBot) else uBot
        val uBotMax = if (sweepU) bandMaxU(uBot) else uBot
        for (i in 0 until sides) {
            val j = (i + 1) % sides
            val uT0 = if (sweepU) uTopMin + (uTopMax - uTopMin) * (i.toFloat() / sides) else uTop
            val uT1 = if (sweepU) uTopMin + (uTopMax - uTopMin) * ((i + 1).toFloat() / sides) else uTop
            val uB0 = if (sweepU) uBotMin + (uBotMax - uBotMin) * (i.toFloat() / sides) else uBot
            val uB1 = if (sweepU) uBotMin + (uBotMax - uBotMin) * ((i + 1).toFloat() / sides) else uBot
            addTexturedTri(ring[j], ring[i], topApex, uT1, 0.45f, uT0, 0.45f, (uTopMin + uTopMax) * 0.5f, 0.96f)
            addTexturedTri(ring[i], ring[j], botApex, uB0, 0.50f, uB1, 0.50f, (uBotMin + uBotMax) * 0.5f, 0.05f)
        }
    }

    // Convex, coplanar paper panes share one vertex per corner. Affine UVs
    // preserve the lattice continuously across the internal diagonals.
    fun addPane(corners: Array<Vec3>, outline: Array<Pair<Float, Float>>, tone: Float) {
        val normal = (corners[1] - corners[0]).cross(corners[2] - corners[0]).normalized()
        val start = vertexCount
        val uMid = (bandMinU(tone) + bandMaxU(tone))*0.5f
        val halfWidth = (bandMaxU(tone) - uMid)*0.92f
        for (i in corners.indices) {
            val (right, up) = outline[i]
            pushVertex(corners[i], normal, uMid + right*halfWidth, 0.5f + up*0.44f)
            if (i >= 2) idx.add3(start, start+i-1, start+i)
        }
    }

    // A tilted, off-centre leaf pad. Rim vertices belong to both halves so the
    // silhouette varies without a seam in the normals or an extra material band.
    fun addCrown(center: Vec3, radius: Float, tone: Float, angle: Float, sides: Int = 5) {
        val top = pushVertex(center + Vec3(0.14f*cos(angle), 0.68f, 0.14f*sin(angle))*radius,
            Vec3(0f,1f,0f), tone, 0.95f)
        val base = pushVertex(center - Vec3(0f, radius*0.52f, 0f), Vec3(0f,-1f,0f), tone, 0.05f)
        val start = vertexCount
        for (i in 0 until sides) {
            val a = angle + i*(2f*PI.toFloat()/sides)
            val height = 0.18f*sin(2f*a)
            val n = Vec3(cos(a), height, sin(a)).normalized()
            val p = center + n*(radius*(0.99f + 0.13f*cos(a*3f)))
            pushVertex(p, n, tone + 0.054f*cos(a), 0.48f + height)
        }
        for (i in 0 until sides) {
            val a = start+i
            val b = start+(i+1)%sides
            idx.add3(b, a, top)
            idx.add3(a, b, base)
        }
    }

    /** From the lower edge a-b to ridge d-c, raised tile rolls follow the pitch over a 2D-textured tile bed. */
    fun addRibbedSlope(a: Vec3, b: Vec3, c: Vec3, d: Vec3, count: Int, u: Float = 0.15f) {
        addBandQuad(a, b, c, d, bandU = u, vBot = 0.04f, vTop = 0.96f, sweepU = true)
        val base = b - a
        val ridge = c - d
        val halfWidth = base.normalized() * (0.016f * IsleSpec.CELL_SIZE)
        val lift = Vec3(0f, 0.021f * IsleSpec.CELL_SIZE, 0f)
        for (i in 1..count) {
            val t = i.toFloat() / (count + 1)
            val lo = a + base * t
            val hi = d + ridge * t
            // Keep exact u = 0.45f on rib rolls for crisp specular tile highlight & test invariants
            addBandQuad(lo - halfWidth, lo + lift, hi + lift, hi - halfWidth, bandU = 0.45f, vBot = 0.06f, vTop = 0.94f, sweepU = false)
            addBandQuad(lo + lift, lo + halfWidth, hi + halfWidth, hi + lift, bandU = 0.45f, vBot = 0.06f, vTop = 0.94f, sweepU = false)
            addTexturedTri(lo - halfWidth, lo + halfWidth, lo + lift, 0.45f, 0.06f, 0.45f, 0.06f, 0.45f, 0.25f)
        }
    }

    /**
     * Swept Oriental upturned roof tier with flared upturned corners (飞檐翘角).
     */
    fun addSweptOrientalRoof(
        cx: Float, baseY: Float, cz: Float,
        halfX: Float, halfZ: Float,
        height: Float,
        ridgeHalfX: Float = 0f,
        ridgeHalfZ: Float = 0f,
        eaveFlare: Float = 0.18f,
        cornerLift: Float = 0.16f,
        uMain: Float = 0.15f,
        uEave: Float = 0.45f,
    ) {
        val midY = baseY + height * 0.34f
        val topY = baseY + height
        val eaveX = halfX * (1f + eaveFlare)
        val eaveZ = halfZ * (1f + eaveFlare)
        val cornerY = baseY + height * cornerLift

        val mX = halfX * 0.72f
        val mZ = halfZ * 0.72f
        val m0 = Vec3(cx - mX, midY, cz - mZ) // NW
        val m1 = Vec3(cx + mX, midY, cz - mZ) // NE
        val m2 = Vec3(cx + mX, midY, cz + mZ) // SE
        val m3 = Vec3(cx - mX, midY, cz + mZ) // SW

        val c0 = Vec3(cx - eaveX, cornerY, cz - eaveZ) // NW
        val c1 = Vec3(cx + eaveX, cornerY, cz - eaveZ) // NE
        val c2 = Vec3(cx + eaveX, cornerY, cz + eaveZ) // SE
        val c3 = Vec3(cx - eaveX, cornerY, cz + eaveZ) // SW

        val eN = Vec3(cx, baseY, cz - eaveZ * 0.94f)
        val eE = Vec3(cx + eaveX * 0.94f, baseY, cz)
        val eS = Vec3(cx, baseY, cz + eaveZ * 0.94f)
        val eW = Vec3(cx - eaveX * 0.94f, baseY, cz)

        // Lower curved skirt (keep exact uEave while sweeping V 0.04..0.48 for eave drip shadow)
        fun skirtTri(p0: Vec3, p1: Vec3, p2: Vec3, v0: Float, v1: Float, v2: Float) {
            addTexturedTri(p0, p1, p2, uEave, v0, uEave, v1, uEave, v2)
        }
        // South (+Z)
        skirtTri(c3, eS, m3, 0.08f, 0.04f, 0.48f)
        skirtTri(eS, m2, m3, 0.04f, 0.48f, 0.48f)
        skirtTri(eS, c2, m2, 0.04f, 0.08f, 0.48f)
        // North (-Z)
        skirtTri(c1, eN, m1, 0.08f, 0.04f, 0.48f)
        skirtTri(eN, m0, m1, 0.04f, 0.48f, 0.48f)
        skirtTri(eN, c0, m0, 0.04f, 0.08f, 0.48f)
        // East (+X)
        skirtTri(c2, eE, m2, 0.08f, 0.04f, 0.48f)
        skirtTri(eE, m1, m2, 0.04f, 0.48f, 0.48f)
        skirtTri(eE, c1, m1, 0.04f, 0.08f, 0.48f)
        // West (-X)
        skirtTri(c0, eW, m0, 0.08f, 0.04f, 0.48f)
        skirtTri(eW, m3, m0, 0.04f, 0.48f, 0.48f)
        skirtTri(eW, c3, m3, 0.04f, 0.08f, 0.48f)

        // Two bands of tile ends follow the raised corners.
        val eaves = arrayOf(c3,eS,c2,eE,c1,eN,c0,eW)
        val lip = Vec3(0f, 0.032f*IsleSpec.CELL_SIZE, 0f)
        for (i in eaves.indices) {
            val a = eaves[i]
            val b = eaves[(i+1)%eaves.size]
            addQuad(a-lip, b-lip, b, a, u = 0.85f)
            val ledge = (Vec3(cx,baseY,cz)-(a+b)*0.5f)*0.075f
            addQuad(a, b, b+ledge+lip*0.35f, a+ledge+lip*0.35f, u = 0.61f)
        }

        // Underside soffit skirt
        val b0 = Vec3(cx - halfX * 0.85f, baseY - height * 0.04f, cz - halfZ * 0.85f)
        val b1 = Vec3(cx + halfX * 0.85f, baseY - height * 0.04f, cz - halfZ * 0.85f)
        val b2 = Vec3(cx + halfX * 0.85f, baseY - height * 0.04f, cz + halfZ * 0.85f)
        val b3 = Vec3(cx - halfX * 0.85f, baseY - height * 0.04f, cz + halfZ * 0.85f)
        addBandQuad(b0, b1, b2, b3, uEave, vBot = 0.04f, vTop = 0.25f, sweepU = false)

        // Upper steep slope to ridge / apex (full 2D band sweep for crisp tile texture)
        val t0 = Vec3(cx - ridgeHalfX, topY, cz - ridgeHalfZ)
        val t1 = Vec3(cx + ridgeHalfX, topY, cz - ridgeHalfZ)
        val t2 = Vec3(cx + ridgeHalfX, topY, cz + ridgeHalfZ)
        val t3 = Vec3(cx - ridgeHalfX, topY, cz + ridgeHalfZ)
        val uL = bandMinU(uMain)
        val uR = bandMaxU(uMain)
        val uM = (uL + uR) * 0.5f

        val hips = arrayOf(c0, c1, c2, c3)
        val bends = arrayOf(m0, m1, m2, m3)
        val peaks = arrayOf(t0, t1, t2, t3)
        for (i in hips.indices) {
            val a = hips[i]
            val b = bends[i]
            val c = peaks[i]
            val w = Vec3(a.z-cz, 0f, cx-a.x).normalized()*(0.023f*IsleSpec.CELL_SIZE)
            for (sign in listOf(-1f,1f)) {
                val side = w*sign
                addQuad(a+side, a+lip*1.45f, b+lip, b+side, u = 0.61f)
                addQuad(b+side, b+lip, c+lip, c+side, u = 0.44f)
            }
        }

        if (ridgeHalfX < 1e-5f && ridgeHalfZ < 1e-5f) {
            val apex = Vec3(cx, topY, cz)
            addTexturedTri(m3, m2, apex, uL, 0.08f, uR, 0.08f, uM, 0.96f)
            addTexturedTri(m1, m0, apex, uL, 0.08f, uR, 0.08f, uM, 0.96f)
            addTexturedTri(m2, m1, apex, uL, 0.08f, uR, 0.08f, uM, 0.96f)
            addTexturedTri(m0, m3, apex, uL, 0.08f, uR, 0.08f, uM, 0.96f)
        } else if (ridgeHalfZ == 0f) {
            addRibbedSlope(m3, m2, t2, t3, count = 3, u = uMain)
            addRibbedSlope(m1, m0, t0, t1, count = 3, u = uMain)
            addTexturedTri(m2, m1, t1, uL, 0.08f, uR, 0.08f, uM, 0.96f)
            addTexturedTri(m0, m3, t3, uL, 0.08f, uR, 0.08f, uM, 0.96f)
        } else {
            addBandQuad(m3, m2, t2, t3, uMain, vBot = 0.08f, vTop = 0.96f, sweepU = true)
            addBandQuad(m1, m0, t0, t1, uMain, vBot = 0.08f, vTop = 0.96f, sweepU = true)
            addBandQuad(m2, m1, t1, t2, uMain, vBot = 0.08f, vTop = 0.96f, sweepU = true)
            addBandQuad(m0, m3, t3, t0, uMain, vBot = 0.08f, vTop = 0.96f, sweepU = true)
            if (ridgeHalfX > 1e-5f && ridgeHalfZ > 1e-5f) {
                addBandQuad(t3, t2, t1, t0, uMain, vBot = 0.70f, vTop = 0.96f, sweepU = true)
            }
        }
    }

    fun build(): BucketMeshData = BucketMeshData(
        bucket = bucket,
        positions = pos.toFloatArray(),
        normals = norm.toFloatArray(),
        uvs = uv.toFloatArray(),
        triangleIndices = idx.toIntArray(),
    )
}
