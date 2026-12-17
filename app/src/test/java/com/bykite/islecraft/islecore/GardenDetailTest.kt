package com.bykite.islecraft.islecore

import org.junit.Assert.assertTrue
import org.junit.Test

class GardenDetailTest {
    @Test fun lanternReachFitsTheStaticGeometryBudget() {
        val result = IsleGrammarEngine.build(IslePresets.LANTERN_REACH.grid)
        val m = result.metrics
        val breakdown = MaterialBucket.entries.joinToString { bucket ->
            val mesh = result.bucket(bucket)
            "$bucket=${mesh.vertexCount}/${mesh.triangleCount}"
        }
        val report = "${m.totalVertices} vertices, ${m.totalTriangles} triangles ($breakdown)"
        println(report)
        assertTrue(report, m.totalVertices <= 45000 && m.totalTriangles <= 26000)
    }

    @Test fun crownFacesPointOutwardAndStayInTheirAtlasBand() {
        for (sides in listOf(4, 5, 7)) {
            val leaves = BucketMeshBuilder(MaterialBucket.FOLIAGE)
            leaves.addCrown(Vec3(0f,0f,0f), IsleSpec.CELL_SIZE*0.28f, 0.375f, 1.7f, sides)
            val mesh = leaves.build()
            assertTrue(mesh.triangleCount == sides*2 && mesh.vertexCount == sides+2)
            assertTrue((0 until mesh.vertexCount).all { mesh.uvs[it*2] in 0.265f..0.485f })
            fun point(i: Int): Vec3 {
                val offset = mesh.triangleIndices[i]*3
                return Vec3(mesh.positions[offset], mesh.positions[offset+1], mesh.positions[offset+2])
            }
            for (i in mesh.triangleIndices.indices step 3) {
                val a = point(i)
                val n = (point(i+1) - a).cross(point(i+2) - a)
                assertTrue(n.x*a.x + n.y*a.y + n.z*a.z > 0f)
            }
        }
    }

    @Test fun rebuildingTheGardenPreservesEveryLeaf() {
        val grid = IslePresets.LANTERN_REACH.grid
        val leaves = IsleGrammarEngine.build(grid).bucket(MaterialBucket.FOLIAGE)
        assertTrue(!leaves.isEmpty)
        assertTrue(leaves.sameContentAs(IsleGrammarEngine.build(grid).bucket(MaterialBucket.FOLIAGE)))
    }
}
