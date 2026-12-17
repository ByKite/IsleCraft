package com.bykite.islecraft.islecore

import java.nio.ByteBuffer
import org.junit.Assert.*
import org.junit.Test

class MeshPackingTest {
    @Test fun allIslandStreamsMatchSdkLayoutAcrossBlockBoundaries() {
        val pack = MeshPacking()
        for (m in IsleGrammarEngine.build(IslePresets.LANTERN_REACH.grid).batches) {
            val v = ByteBuffer.allocateDirect(m.vertexCount*52 + 4)
            v.position(4)
            pack.vertices(v,m.positions,m.normals,m.uvs)
            assertEquals(0,v.remaining())
            v.position(4)
            for (i in 0 until m.vertexCount) {
                for (j in 0..2) assertEquals(m.positions[i*3+j], v.float, 0f)
                for (j in 0..2) assertEquals(m.normals[i*3+j], v.float, 0f)
                val x=v.float
                val y=v.float
                val z=v.float
                val p=i*3
                assertEquals(0f,x*m.normals[p]+y*m.normals[p+1]+z*m.normals[p+2],0.0001f)
                assertEquals(1f,x*x+y*y+z*z,0.0001f)
                assertEquals(1f,v.float,0f)
                assertEquals(m.uvs[2*i],v.float,0f)
                assertEquals(m.uvs[2*i+1],v.float,0f)
                assertEquals(-1,v.int)
            }
        }
    }

    @Test fun indicesPreserveUnsignedValuesAndPartialLastBlock() {
        val pack=MeshPacking()
        for (narrow in listOf(true,false)) {
            val src=IntArray(2051) { (if (narrow) 65534 else 500000) - it }
            val buf=ByteBuffer.allocateDirect(src.size * (if (narrow) 2 else 4))
            pack.indices(buf,src,narrow)
            assertEquals(0,buf.remaining())
            buf.rewind()
            for (value in src) assertEquals(value, if (narrow) buf.short.toInt() and 65535 else buf.int)
        }
    }
}
