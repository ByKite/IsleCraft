package com.bykite.islecraft.islecore

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.sqrt

/** Owned by one scene. Batch direct-buffer writes instead of crossing NIO once per attribute. */
internal class MeshPacking {
    private val words = IntArray(256 * 13)
    private val shorts = ShortArray(1024)

    fun vertices(buffer: ByteBuffer, pos: FloatArray, norm: FloatArray, uv: FloatArray) {
        val output = buffer.order(ByteOrder.LITTLE_ENDIAN).asIntBuffer()
        var u = 0
        var w = 0
        for (p in pos.indices step 3) {
            for (a in p..p+2) words[w++] = pos[a].toRawBits()
            for (a in p..p+2) words[w++] = norm[a].toRawBits()
            val x = norm[p]
            val y = norm[p+1]
            val z = norm[p+2]
            // Cross a nonparallel axis with the unit normal to form the tangent.
            val upright = abs(y) >= 0.9f
            val axis = if (upright) y else x
            val inv = 1f / sqrt(axis*axis + z*z).coerceAtLeast(1e-6f)
            words[w++] = if (upright) 0 else (z*inv).toRawBits()
            words[w++] = if (upright) (-z*inv).toRawBits() else 0
            words[w++] = (if (upright) y*inv else -x*inv).toRawBits()
            words[w++] = 1f.toRawBits()
            words[w++] = uv[u++].toRawBits()
            words[w++] = uv[u++].toRawBits()
            words[w++] = -1
            if (w == words.size) {
                output.put(words)
                w = 0
            }
        }
        if (w > 0) output.put(words, 0, w)
        buffer.position(buffer.position() + output.position()*4)
    }

    fun indices(buffer: ByteBuffer, indices: IntArray, narrow: Boolean) {
        buffer.order(ByteOrder.LITTLE_ENDIAN)
        if (narrow) {
            val output = buffer.asShortBuffer()
            for (start in indices.indices step shorts.size) {
                val count = minOf(indices.size-start, shorts.size)
                for (i in 0 until count) shorts[i] = indices[start+i].toShort()
                output.put(shorts, 0, count)
            }
        } else buffer.asIntBuffer().put(indices)
        buffer.position(buffer.position() + indices.size * (if (narrow) 2 else 4))
    }
}
