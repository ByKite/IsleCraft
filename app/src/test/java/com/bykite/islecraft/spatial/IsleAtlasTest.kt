package com.bykite.islecraft.spatial

import com.bykite.islecraft.islecore.*
import org.junit.Assert.*
import org.junit.Test

class IsleAtlasTest {
    private val style = IsleStyle.JIANGNAN
    private val day = IsleThemeResolver.resolve(style, TimeOfDay.DAY)

    private fun pixels(bucket: MaterialBucket) =
        IsleProceduralTextures.computeBucketPixels(style, bucket, day.buckets.getValue(bucket))

    @Test fun atlasBudgetAndFourBandCoverage() {
        val w = IsleProceduralTextures.ATLAS_W
        val h = IsleProceduralTextures.ATLAS_H
        assertEquals(0, w % 4)
        assertTrue(w / 4 >= 32 && h >= 64)
        assertTrue(w * h * MaterialBucket.entries.size <= 57344)
        for (bucket in MaterialBucket.entries) {
            val atlas = pixels(bucket)
            assertEquals(w * h, atlas.size)
            assertTrue(atlas.all { (it ushr 24) >= 215 })
            val centers = (0..3).map { atlas[h / 2 * w + it * w / 4 + w / 8] }
            assertEquals(bucket.id, 4, centers.distinct().size)
        }
    }

    @Test fun canalHasShadedBanksAndIrregularReflections() {
        val w = IsleProceduralTextures.ATLAS_W
        val h = IsleProceduralTextures.ATLAS_H
        val water = pixels(MaterialBucket.WATER)
        fun green(x: Int, y: Int) = (water[y * w + w / 4 + x] ushr 8) and 255
        val bank = (0 until h).map { green(2, it) }
        val channel = (0 until h).map { green(w / 5, it) }
        assertTrue(channel.average() - bank.average() > 30)
        assertTrue(channel.max() - channel.min() > 12)
        // The mesh joins V=0.06 to V=0.94. Check the actual bilinear edge samples.
        fun sample(x: Int, v: Float): Float {
            val y = v * h - 0.5f
            val i = y.toInt()
            return green(x, i) + (y - i) * (green(x, i + 1) - green(x, i))
        }
        for (x in 2 until w / 4 - 2) {
            assertEquals(sample(x, 0.06f), sample(x, 0.94f), 2f)
        }
        assertArrayEquals(water, pixels(MaterialBucket.WATER))
    }
}
