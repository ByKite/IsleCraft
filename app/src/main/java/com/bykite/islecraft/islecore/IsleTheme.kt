package com.bykite.islecraft.islecore

/**
 * Pure Kotlin RGB color container (0f..1f) for deterministic theming & lighting.
 */
data class Rgb(val r: Float, val g: Float, val b: Float) {
    fun scaled(factor: Float): Rgb = Rgb(
        (r * factor).coerceIn(0f, 1.5f),
        (g * factor).coerceIn(0f, 1.5f),
        (b * factor).coerceIn(0f, 1.5f),
    )

    fun toArgbInt(alpha: Int = 255): Int {
        val ri = (r.coerceIn(0f, 1f) * 255f + 0.5f).toInt()
        val gi = (g.coerceIn(0f, 1f) * 255f + 0.5f).toInt()
        val bi = (b.coerceIn(0f, 1f) * 255f + 0.5f).toInt()
        return (alpha shl 24) or (ri shl 16) or (gi shl 8) or bi
    }

    companion object {
        fun hex(rgb: Int): Rgb = Rgb(
            ((rgb ushr 16) and 0xFF) / 255f,
            ((rgb ushr 8) and 0xFF) / 255f,
            (rgb and 0xFF) / 255f,
        )
    }
}

/**
 * 4-stop procedural ramp per material bucket so a single ModelEntity renders rich tonal variation.
 */
data class BucketPalette(
    val stop0: Rgb,
    val stop1: Rgb,
    val stop2: Rgb,
    val stop3: Rgb,
    val roughness: Float,
    val metallic: Float,
    val baseTint: Rgb = Rgb(1f, 1f, 1f),
    val emissiveTint: Rgb = Rgb(0f, 0f, 0f),
    val opacity: Float = 1f,
) {
    fun stops(): List<Rgb> = listOf(stop0, stop1, stop2, stop3)
}

data class AtmosphereLights(
    val keyColor: Rgb,
    val keyIntensity: Float,
    val keyPitchDeg: Float,
    val keyYawDeg: Float,
    val rimColor: Rgb,
    val rimIntensity: Float,
    val villageGlowColor: Rgb,
    val villageGlowIntensity: Float,
    val villageGlowRadius: Float,
    val ambientTint: Rgb,
    val glowEmissiveScale: Float,
    val nonGlowEmissiveFloor: Float,
    val envLightScale: Float = 1.25f,
    val fillColor: Rgb = Rgb(0.86f, 0.93f, 1.00f),
    val fillIntensity: Float = 1.10f,
)

data class ResolvedTheme(
    val style: IsleStyle,
    val timeOfDay: TimeOfDay,
    val buckets: Map<MaterialBucket, BucketPalette>,
    val lights: AtmosphereLights,
)

object IsleThemeResolver {

    fun resolve(style: IsleStyle, time: TimeOfDay): ResolvedTheme {
        val lights = lightsFor(time)
        val raw = baseBucketsFor(style)
        val tuned = raw.mapValues { (bucket, p) ->
            when (bucket) {
                MaterialBucket.GLOW -> {
                    val emScale = lights.glowEmissiveScale
                    val tint = when (time) {
                        TimeOfDay.DAY -> Rgb(0.95f, 0.90f, 0.80f)
                        TimeOfDay.DUSK -> Rgb(1.00f, 0.95f, 0.85f)
                        TimeOfDay.NIGHT -> Rgb(1.00f, 0.98f, 0.92f)
                    }
                    p.copy(
                        baseTint = tint,
                        emissiveTint = Rgb(emScale, emScale * 0.84f, emScale * 0.65f),
                        roughness = if (time == TimeOfDay.NIGHT) 0.15f else 0.35f,
                    )
                }

                MaterialBucket.WATER -> {
                    val waterEmissive = when (time) {
                        TimeOfDay.DAY -> Rgb(0.10f, 0.24f, 0.24f)
                        TimeOfDay.DUSK -> Rgb(0.12f, 0.18f, 0.23f)
                        TimeOfDay.NIGHT -> Rgb(0.07f, 0.16f, 0.26f)
                    }
                    p.copy(
                        baseTint = lights.ambientTint,
                        emissiveTint = waterEmissive,
                        // Broaden highlights to avoid tiny specular flashes during head motion.
                        roughness = 0.21f,
                        metallic = 0.04f,
                    )
                }

                else -> {
                    val floor = lights.nonGlowEmissiveFloor
                    p.copy(
                        baseTint = lights.ambientTint,
                        emissiveTint = lights.fillColor.scaled(floor),
                    )
                }
            }
        }
        return ResolvedTheme(style, time, tuned, lights)
    }

    private fun lightsFor(time: TimeOfDay): AtmosphereLights = when (time) {
        TimeOfDay.DAY -> AtmosphereLights(
            keyColor = Rgb(1.00f, 0.97f, 0.90f),
            keyIntensity = 2.45f,
            keyPitchDeg = -44f,
            keyYawDeg = 36f,
            rimColor = Rgb(0.72f, 0.90f, 1.00f),
            rimIntensity = 1.15f,
            villageGlowColor = Rgb(1.00f, 0.88f, 0.68f),
            villageGlowIntensity = 0.28f,
            villageGlowRadius = 1.45f,
            ambientTint = Rgb(1.00f, 1.00f, 0.99f),
            glowEmissiveScale = 0.06f,
            nonGlowEmissiveFloor = 0.08f,
            envLightScale = 1.38f,
            fillColor = Rgb(0.86f, 0.93f, 1.00f),
            fillIntensity = 1.18f,
        )

        TimeOfDay.DUSK -> AtmosphereLights(
            keyColor = Rgb(1.00f, 0.70f, 0.43f),
            keyIntensity = 2.94f,
            keyPitchDeg = -36f,
            keyYawDeg = 43f,
            rimColor = Rgb(0.57f, 0.65f, 0.98f),
            rimIntensity = 1.05f,
            villageGlowColor = Rgb(1.00f, 0.62f, 0.22f),
            villageGlowIntensity = 1.55f,
            villageGlowRadius = 1.55f,
            ambientTint = Rgb(1f, 0.96f, 0.98f),
            glowEmissiveScale = 0.92f,
            nonGlowEmissiveFloor = 0.06f,
            envLightScale = 0.77f,
            fillColor = Rgb(0.53f, 0.71f, 1f),
            fillIntensity = 0.82f,
        )

        TimeOfDay.NIGHT -> AtmosphereLights(
            keyColor = Rgb(0.46f, 0.64f, 0.98f),
            keyIntensity = 0.96f,
            keyPitchDeg = -52f,
            keyYawDeg = -36f,
            rimColor = Rgb(0.34f, 0.54f, 0.92f),
            rimIntensity = 0.88f,
            villageGlowColor = Rgb(1.00f, 0.58f, 0.22f),
            villageGlowIntensity = 2.75f,
            villageGlowRadius = 1.35f,
            ambientTint = Rgb(0.64f, 0.72f, 0.88f),
            glowEmissiveScale = 1.65f,
            nonGlowEmissiveFloor = 0.04f,
            envLightScale = 0.44f,
            fillColor = Rgb(0.44f, 0.58f, 0.90f),
            fillIntensity = 0.58f,
        )
    }

    private fun baseBucketsFor(style: IsleStyle): Map<MaterialBucket, BucketPalette> = when (style) {
        IsleStyle.JIANGNAN -> mapOf(
            MaterialBucket.ROCK to BucketPalette(
                stop0 = Rgb.hex(0x6D8268), // mossy collar
                stop1 = Rgb.hex(0x67727D), // warm ink-slate cliff
                stop2 = Rgb.hex(0x4E5863), // mid shadow cliff
                stop3 = Rgb.hex(0x363F49), // deep hanging spire
                roughness = 0.86f, metallic = 0.02f,
            ),
            MaterialBucket.WATER to BucketPalette(
                stop0 = Rgb.hex(0x88DABC), // sunlit shallow jade bank
                stop1 = Rgb.hex(0x329E9F), // jade green Jiangnan canal
                stop2 = Rgb.hex(0x256E78), // deep emerald pool
                stop3 = Rgb.hex(0xD2F7F2), // ripple foam highlight
                roughness = 0.10f, metallic = 0.14f, opacity = 0.78f,
            ),
            MaterialBucket.WALL to BucketPalette(
                stop0 = Rgb.hex(0xFFFCF4), // crisp ivory whitewash plaster (粉墙)
                stop1 = Rgb.hex(0xEAE4D9), // weathered plaster trim & arch voussoirs
                stop2 = Rgb.hex(0xB3BFBD), // carved Jiangnan bluestone (青石板)
                stop3 = Rgb.hex(0x74818C), // stone embankment & masonry courses
                roughness = 0.76f, metallic = 0.02f,
            ),
            MaterialBucket.ROOF to BucketPalette(
                stop0 = Rgb.hex(0x40566A), // ink-blue slate tiles (黛瓦)
                stop1 = Rgb.hex(0x69808B), // upturned eave underside
                stop2 = Rgb.hex(0x8294A5), // ornate ridgepole & finial
                stop3 = Rgb.hex(0x27313E), // horse-head tile coping
                roughness = 0.53f, metallic = 0.03f,
            ),
            MaterialBucket.WOOD to BucketPalette(
                stop0 = Rgb.hex(0x693E2D), // dark cedar pillars
                stop1 = Rgb.hex(0xB95A39), // warm lacquered railings & lattice
                stop2 = Rgb.hex(0x815437), // bridge timber
                stop3 = Rgb.hex(0x634431), // tree trunk bark
                roughness = 0.68f, metallic = 0.04f,
            ),
            MaterialBucket.FOLIAGE to BucketPalette(
                stop0 = Rgb.hex(0xA9C957), // sunlit tender leaf
                stop1 = Rgb.hex(0x419667), // lush Jiangnan jade
                stop2 = Rgb.hex(0x1D675A), // weeping willow deep green
                stop3 = Rgb.hex(0xFF8794), // subtle spring peach-blossom tip
                roughness = 0.80f, metallic = 0.02f,
            ),
            MaterialBucket.GLOW to BucketPalette(
                stop0 = Rgb.hex(0xFFCA6B), // warm honey window lattice
                stop1 = Rgb.hex(0xFFE3A3), // soft rice-paper window
                stop2 = Rgb.hex(0xFF9C42), // amber porch light
                stop3 = Rgb.hex(0xFF5436), // vivid Jiangnan red lantern
                roughness = 0.25f, metallic = 0.02f,
            ),
        )

        IsleStyle.MOUNTAIN_TOWN -> mapOf(
            MaterialBucket.ROCK to BucketPalette(
                stop0 = Rgb.hex(0x8B775C),
                stop1 = Rgb.hex(0x7B5E4B),
                stop2 = Rgb.hex(0x5E4539),
                stop3 = Rgb.hex(0x412E28),
                roughness = 0.88f, metallic = 0.03f,
            ),
            MaterialBucket.WATER to BucketPalette(
                stop0 = Rgb.hex(0x559EA0),
                stop1 = Rgb.hex(0x36727E),
                stop2 = Rgb.hex(0x245160),
                stop3 = Rgb.hex(0xD8D7C8),
                roughness = 0.14f, metallic = 0.14f, opacity = 0.80f,
            ),
            MaterialBucket.WALL to BucketPalette(
                stop0 = Rgb.hex(0xF2E3CA), // warm sandstone plaster
                stop1 = Rgb.hex(0xDCC7A8),
                stop2 = Rgb.hex(0xA48D75), // mountain stone terrace
                stop3 = Rgb.hex(0x7A6656),
                roughness = 0.80f, metallic = 0.03f,
            ),
            MaterialBucket.ROOF to BucketPalette(
                stop0 = Rgb.hex(0x4D3232), // deep mahogany-charcoal tiles
                stop1 = Rgb.hex(0x6D453F),
                stop2 = Rgb.hex(0xC9985A), // gilded mountain-temple ridge
                stop3 = Rgb.hex(0x3B2526),
                roughness = 0.52f, metallic = 0.12f,
            ),
            MaterialBucket.WOOD to BucketPalette(
                stop0 = Rgb.hex(0x732A22), // vermilion lacquer pillars
                stop1 = Rgb.hex(0xA83C2D), // red timber corridors
                stop2 = Rgb.hex(0x6D3B28),
                stop3 = Rgb.hex(0x54382B),
                roughness = 0.62f, metallic = 0.06f,
            ),
            MaterialBucket.FOLIAGE to BucketPalette(
                stop0 = Rgb.hex(0xD96C3B), // autumn maple orange
                stop1 = Rgb.hex(0xB84632), // crimson mountain leaf
                stop2 = Rgb.hex(0x4A774F), // evergreen pine
                stop3 = Rgb.hex(0xF2B544), // golden ginkgo tip
                roughness = 0.78f, metallic = 0.02f,
            ),
            MaterialBucket.GLOW to BucketPalette(
                stop0 = Rgb.hex(0xFFB84D),
                stop1 = Rgb.hex(0xFFD98A),
                stop2 = Rgb.hex(0xFF7B29),
                stop3 = Rgb.hex(0xFF3326), // fiery mountain-town lantern
                roughness = 0.22f, metallic = 0.02f,
            ),
        )

        IsleStyle.AZURE_ISLE -> mapOf(
            MaterialBucket.ROCK to BucketPalette(
                stop0 = Rgb.hex(0x9AB08E),
                stop1 = Rgb.hex(0xB8B0A0), // sunlit limestone cliff
                stop2 = Rgb.hex(0x8E887B),
                stop3 = Rgb.hex(0x69645C),
                roughness = 0.84f, metallic = 0.02f,
            ),
            MaterialBucket.WATER to BucketPalette(
                stop0 = Rgb.hex(0x4CE0E8), // bright turquoise lagoon
                stop1 = Rgb.hex(0x1CB0D4), // Aegean sea blue
                stop2 = Rgb.hex(0x147FB0),
                stop3 = Rgb.hex(0xD8FAFF), // white surf glint
                roughness = 0.10f, metallic = 0.18f, opacity = 0.76f,
            ),
            MaterialBucket.WALL to BucketPalette(
                stop0 = Rgb.hex(0xFAFBFD), // crisp sea-salt whitewash
                stop1 = Rgb.hex(0xE6EDF4),
                stop2 = Rgb.hex(0xC2CBD4), // pale harbor stone
                stop3 = Rgb.hex(0x96A4B2),
                roughness = 0.74f, metallic = 0.02f,
            ),
            MaterialBucket.ROOF to BucketPalette(
                stop0 = Rgb.hex(0x1E65B8), // Mediterranean cerulean blue
                stop1 = Rgb.hex(0x3282D4),
                stop2 = Rgb.hex(0x8FC4F5), // white-blue ridge highlight
                stop3 = Rgb.hex(0x184F94),
                roughness = 0.48f, metallic = 0.08f,
            ),
            MaterialBucket.WOOD to BucketPalette(
                stop0 = Rgb.hex(0x7C5E46), // sun-bleached driftwood
                stop1 = Rgb.hex(0x3B7CB8), // coastal blue timber rails
                stop2 = Rgb.hex(0x967558),
                stop3 = Rgb.hex(0x6E5644),
                roughness = 0.70f, metallic = 0.04f,
            ),
            MaterialBucket.FOLIAGE to BucketPalette(
                stop0 = Rgb.hex(0x62B576), // coastal olive-jade
                stop1 = Rgb.hex(0x3E8E62),
                stop2 = Rgb.hex(0x2D6D52),
                stop3 = Rgb.hex(0xEE6C9C), // bougainvillea blossom accent
                roughness = 0.78f, metallic = 0.02f,
            ),
            MaterialBucket.GLOW to BucketPalette(
                stop0 = Rgb.hex(0xFFD578),
                stop1 = Rgb.hex(0xFFF0C2),
                stop2 = Rgb.hex(0xFFA84C),
                stop3 = Rgb.hex(0xFF7B47), // warm coral harbor lantern
                roughness = 0.24f, metallic = 0.02f,
            ),
        )
    }
}
