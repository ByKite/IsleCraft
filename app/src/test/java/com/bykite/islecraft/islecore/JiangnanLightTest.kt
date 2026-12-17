package com.bykite.islecraft.islecore

import org.junit.Assert.*
import org.junit.Test

class JiangnanLightTest {
    @Test fun duskKeepsShadowsCoolAndPaperLightsWarmThroughNight() {
        for (time in listOf(TimeOfDay.DUSK, TimeOfDay.NIGHT)) {
            val theme = IsleThemeResolver.resolve(IsleStyle.JIANGNAN, time)
            val glow = theme.buckets.getValue(MaterialBucket.GLOW).emissiveTint
            val wall = theme.buckets.getValue(MaterialBucket.WALL).emissiveTint
            val water = theme.buckets.getValue(MaterialBucket.WATER)
            assertTrue(glow.r > glow.g && glow.g > glow.b)
            assertTrue(wall.b > wall.r)
            assertTrue(water.emissiveTint.b > water.emissiveTint.r)
            assertTrue(water.roughness >= 0.18f)
        }
    }
}
