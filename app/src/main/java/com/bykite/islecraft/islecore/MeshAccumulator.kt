package com.bykite.islecraft.islecore

import kotlin.math.*

/**
 * Lightweight primitive vector and per-bucket mesh builder with exact CCW outward face normals.
 * Uses primitive GrowableFloatArray / GrowableIntArray to keep full-island rebuilds < 6 ms.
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
     * Emits a flat-shaded CCW triangle with exact unit outward normal.
     * Skips degenerate zero-area triangles safely.
     */
    fun addTri(a: Vec3, b: Vec3, c: Vec3, u: Float = 0.5f, v: Float = 0.5f) {
        val cross = (b - a).cross(c - a)
        val len = cross.length()
        if (len < 1e-9f || len.isNaN() || len.isInfinite()) return
        val n = Vec3(cross.x / len, cross.y / len, cross.z / len)
        val i0 = pushVertex(a, n, u, v)
        val i1 = pushVertex(b, n, u, v)
        val i2 = pushVertex(c, n, u, v)
        idx.add3(i0, i1, i2)
    }

    /**
     * Emits a flat-shaded CCW quad split into two triangles.
     */
    fun addQuad(a: Vec3, b: Vec3, c: Vec3, d: Vec3, u: Float = 0.5f, v: Float = 0.5f) {
        val cross = (b - a).cross(c - a)
        val len = cross.length()
        if (len < 1e-9f || len.isNaN() || len.isInfinite()) {
            addTri(a, c, d, u, v)
            return
        }
        val n = Vec3(cross.x / len, cross.y / len, cross.z / len)
        val i0 = pushVertex(a, n, u, v)
        val i1 = pushVertex(b, n, u, v)
        val i2 = pushVertex(c, n, u, v)
        val i3 = pushVertex(d, n, u, v)
        idx.add3(i0, i1, i2)
        idx.add3(i0, i2, i3)
    }

    /**
     * Axis-aligned box with selectable shade U coordinate and optional top/bottom skipping.
     */
    fun addBox(
        x0: Float, y0: Float, z0: Float,
        x1: Float, y1: Float, z1: Float,
        u: Float = 0.5f,
        topU: Float = u,
        includeTop: Boolean = true,
        includeBottom: Boolean = true,
    ) {
        val p000 = Vec3(x0, y0, z0)
        val p100 = Vec3(x1, y0, z0)
        val p101 = Vec3(x1, y0, z1)
        val p001 = Vec3(x0, y0, z1)
        val p010 = Vec3(x0, y1, z0)
        val p110 = Vec3(x1, y1, z0)
        val p111 = Vec3(x1, y1, z1)
        val p011 = Vec3(x0, y1, z1)

        if (includeTop) addQuad(p011, p111, p110, p010, topU)
        if (includeBottom) addQuad(p000, p100, p101, p001, u)
        // +Z front
        addQuad(p001, p101, p111, p011, u)
        // -Z back
        addQuad(p100, p000, p010, p110, u)
        // +X right
        addQuad(p101, p100, p110, p111, u)
        // -X left
        addQuad(p000, p001, p011, p010, u)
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
    ) = addBox(
        cx - hx, cy - hy, cz - hz,
        cx + hx, cy + hy, cz + hz,
        u = u, topU = topU, includeTop = includeTop, includeBottom = includeBottom,
    )

    /**
     * Tapered rectangular frustum (great for roofs, stone plinths, hanging rock strata, lantern bodies).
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

        // +Z
        addQuad(b3, b2, t2, t3, u)
        // -Z
        addQuad(b1, b0, t0, t1, u)
        // +X
        addQuad(b2, b1, t1, t2, u)
        // -X
        addQuad(b0, b3, t3, t0, u)
        if (capTop && hx1 > 1e-6f && hz1 > 1e-6f) addQuad(t3, t2, t1, t0, topU)
        if (capBottom && hx0 > 1e-6f && hz0 > 1e-6f) addQuad(b0, b1, b2, b3, u)
    }

    /**
     * Tapered N-sided prism/cylinder/cone (pillars, trunks, hanging stalactites, finials, lanterns).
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
    ) {
        val bot = Array(sides) { i ->
            val a = angleOffset + (i.toFloat() / sides) * (2f * PI.toFloat())
            Vec3(cx + cos(a) * r0, y0, cz + sin(a) * r0)
        }
        val top = Array(sides) { i ->
            val a = angleOffset + (i.toFloat() / sides) * (2f * PI.toFloat())
            Vec3(cx + dxTop + cos(a) * r1, y1, cz + dzTop + sin(a) * r1)
        }
        for (i in 0 until sides) {
            val j = (i + 1) % sides
            // Looking from outside (+radius), increasing angle goes from +X toward +Z (clockwise around +Y),
            // so bot[j] -> bot[i] -> top[i] -> top[j] is CCW outward!
            if (r1 <= 1e-6f) {
                addTri(bot[j], bot[i], Vec3(cx + dxTop, y1, cz + dzTop), u)
            } else if (r0 <= 1e-6f) {
                addTri(Vec3(cx, y0, cz), top[i], top[j], u)
            } else {
                addQuad(bot[j], bot[i], top[i], top[j], u)
            }
        }
        if (capTop && r1 > 1e-6f) {
            val tc = Vec3(cx + dxTop, y1, cz + dzTop)
            for (i in 0 until sides) {
                val j = (i + 1) % sides
                addTri(tc, top[j], top[i], u)
            }
        }
        if (capBottom && r0 > 1e-6f) {
            val bc = Vec3(cx, y0, cz)
            for (i in 0 until sides) {
                val j = (i + 1) % sides
                addTri(bc, bot[i], bot[j], u)
            }
        }
    }

    /**
     * Sculpted low-poly faceted dome / foliage puff (octahedral-bipyramid or 6-sided diamond dome).
     * Creates charming Monument Valley / Tiny Glade stylized foliage canopies!
     */
    fun addFoliageCluster(
        cx: Float, cy: Float, cz: Float,
        rx: Float, ry: Float, rz: Float,
        sides: Int = 6,
        uTop: Float = 0.16f,
        uBot: Float = 0.56f,
        angleOffset: Float = 0f,
    ) {
        val topApex = Vec3(cx, cy + ry, cz)
        val botApex = Vec3(cx, cy - ry * 0.72f, cz)
        val midY = cy + ry * 0.08f
        val ring = Array(sides) { i ->
            val a = angleOffset + (i.toFloat() / sides) * (2f * PI.toFloat())
            val wobble = 0.90f + 0.16f * sin(a * 3f + cx * 17f)
            Vec3(cx + cos(a) * rx * wobble, midY, cz + sin(a) * rz * wobble)
        }
        for (i in 0 until sides) {
            val j = (i + 1) % sides
            addTri(ring[j], ring[i], topApex, uTop)
            addTri(ring[i], ring[j], botApex, uBot)
        }
    }

    /** From the lower edge a-b to ridge d-c, raised tile rolls follow the pitch. */
    fun addRibbedSlope(a: Vec3, b: Vec3, c: Vec3, d: Vec3, count: Int, u: Float = 0.15f) {
        addQuad(a, b, c, d, u)
        val base = b - a
        val ridge = c - d
        val halfWidth = base.normalized() * (0.016f * IsleSpec.CELL_SIZE)
        val lift = Vec3(0f, 0.021f * IsleSpec.CELL_SIZE, 0f)
        for (i in 1..count) {
            val t = i.toFloat() / (count + 1)
            val lo = a + base * t
            val hi = d + ridge * t
            addQuad(lo - halfWidth, lo + lift, hi + lift, hi - halfWidth, u = 0.45f)
            addQuad(lo + lift, lo + halfWidth, hi + halfWidth, hi + lift, u = 0.45f)
            addTri(lo - halfWidth, lo + halfWidth, lo + lift, u = 0.45f)
        }
    }

    /**
     * Swept Oriental upturned roof tier with flared upturned corners (飞檐翘角)!
     * Combines an upper pitched pyramid/frustum with 4 upturned flaring eave eaves + corner fins.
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

        // Mid waist ring (strictly inside roof slope)
        val mX = halfX * 0.72f
        val mZ = halfZ * 0.72f
        val m0 = Vec3(cx - mX, midY, cz - mZ) // NW
        val m1 = Vec3(cx + mX, midY, cz - mZ) // NE
        val m2 = Vec3(cx + mX, midY, cz + mZ) // SE
        val m3 = Vec3(cx - mX, midY, cz + mZ) // SW

        // Outer corners lifted upward for authentic flying-eave sweep (飞檐)
        val c0 = Vec3(cx - eaveX, cornerY, cz - eaveZ) // NW
        val c1 = Vec3(cx + eaveX, cornerY, cz - eaveZ) // NE
        val c2 = Vec3(cx + eaveX, cornerY, cz + eaveZ) // SE
        val c3 = Vec3(cx - eaveX, cornerY, cz + eaveZ) // SW

        // Outer edge midpoints dip slightly lower than corners -> sweeping concave curve!
        val eN = Vec3(cx, baseY, cz - eaveZ * 0.94f)
        val eE = Vec3(cx + eaveX * 0.94f, baseY, cz)
        val eS = Vec3(cx, baseY, cz + eaveZ * 0.94f)
        val eW = Vec3(cx - eaveX * 0.94f, baseY, cz)

        // Lower curved skirt (8 crisp concave facets)
        // South (+Z)
        addTri(c3, eS, m3, uEave)
        addTri(eS, m2, m3, uEave)
        addTri(eS, c2, m2, uEave)
        // North (-Z)
        addTri(c1, eN, m1, uEave)
        addTri(eN, m0, m1, uEave)
        addTri(eN, c0, m0, uEave)
        // East (+X)
        addTri(c2, eE, m2, uEave)
        addTri(eE, m1, m2, uEave)
        addTri(eE, c1, m1, uEave)
        // West (-X)
        addTri(c0, eW, m0, uEave)
        addTri(eW, m3, m0, uEave)
        addTri(eW, c3, m3, uEave)

        // Underside soffit skirt so looking up from below is clean & solid
        val b0 = Vec3(cx - halfX * 0.85f, baseY - height * 0.04f, cz - halfZ * 0.85f)
        val b1 = Vec3(cx + halfX * 0.85f, baseY - height * 0.04f, cz - halfZ * 0.85f)
        val b2 = Vec3(cx + halfX * 0.85f, baseY - height * 0.04f, cz + halfZ * 0.85f)
        val b3 = Vec3(cx - halfX * 0.85f, baseY - height * 0.04f, cz + halfZ * 0.85f)
        addQuad(b0, b1, b2, b3, uEave)

        // Upper steep slope to ridge / apex
        val t0 = Vec3(cx - ridgeHalfX, topY, cz - ridgeHalfZ)
        val t1 = Vec3(cx + ridgeHalfX, topY, cz - ridgeHalfZ)
        val t2 = Vec3(cx + ridgeHalfX, topY, cz + ridgeHalfZ)
        val t3 = Vec3(cx - ridgeHalfX, topY, cz + ridgeHalfZ)

        if (ridgeHalfX < 1e-5f && ridgeHalfZ < 1e-5f) {
            val apex = Vec3(cx, topY, cz)
            addTri(m3, m2, apex, uMain)
            addTri(m1, m0, apex, uMain)
            addTri(m2, m1, apex, uMain)
            addTri(m0, m3, apex, uMain)
        } else if (ridgeHalfZ == 0f) {
            // A line ridge closes with triangles on the hips, not collapsed quads.
            addRibbedSlope(m3, m2, t2, t3, count = 3, u = uMain)
            addRibbedSlope(m1, m0, t0, t1, count = 3, u = uMain)
            addTri(m2, m1, t1, uMain)
            addTri(m0, m3, t3, uMain)
        } else {
            addQuad(m3, m2, t2, t3, uMain)
            addQuad(m1, m0, t0, t1, uMain)
            addQuad(m2, m1, t1, t2, uMain)
            addQuad(m0, m3, t3, t0, uMain)
            if (ridgeHalfX > 1e-5f && ridgeHalfZ > 1e-5f) {
                addQuad(t3, t2, t1, t0, uMain)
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
