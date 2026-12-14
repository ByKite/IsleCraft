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

    fun buildCloudRingMesh(cellSize: Float = IsleSpec.CELL_SIZE): BucketMeshData {
        val mesh = BucketMeshBuilder(MaterialBucket.WALL)
        // Two sculpted Oriental negative-space cloud ribbons orbiting the floating rock base.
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

    fun buildSkyLanternsMesh(cellSize: Float = IsleSpec.CELL_SIZE): BucketMeshData {
        val mesh = BucketMeshBuilder(MaterialBucket.GLOW)
        val s = cellSize
        repeat(5) { i ->
            val angle = 0.45f + i * 1.32f
            val radius = (3.95f - 0.45f * i) * s
            val x = radius * cos(angle)
            val z = radius * sin(angle)
            val y = (4.26f + 0.65f * i) * s
            mesh.addFrustum(x, y, z, 0.12f*s, 0.12f*s, y + 0.31f*s, 0.21f*s, 0.21f*s, u = 0.74f, capTop = false)
            mesh.addFrustum(x, y + 0.31f*s, z, 0.21f*s, 0.21f*s, y + 0.42f*s, 0.14f*s, 0.14f*s, u = 0.4f, capBottom = false)
            mesh.addCenteredBox(x, y - 0.025f*s, z, 0.13f*s, 0.025f*s, 0.13f*s, u = 0.12f)
            mesh.addPrism(x, y - 0.13f*s, z, 0.040f*s, y - 0.05f*s, 0.015f*s, sides = 5, u = 0.3f)
        }
        return mesh.build()
    }
}
