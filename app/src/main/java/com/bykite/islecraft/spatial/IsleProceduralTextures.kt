package com.bykite.islecraft.spatial

import android.graphics.Bitmap
import android.util.Log
import com.bykite.islecraft.islecore.*
import com.pico.spatial.core.ecs.resource.MaterialTextureParameter
import com.pico.spatial.core.ecs.resource.MaterialTextureSampler
import com.pico.spatial.core.ecs.resource.SamplerWrapMode
import com.pico.spatial.core.ecs.resource.TextureColorSpace
import com.pico.spatial.core.ecs.resource.TextureCreateOption
import com.pico.spatial.core.ecs.resource.TextureMipmapMode
import com.pico.spatial.core.ecs.resource.TextureResource
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.sin

/**
 * Pure procedural 2D PBR texture atlas and spatial VFX library (zero external image assets).
 * Generates 128x64 4-band SRGB mipmapped atlases (lazily per architectural style for fast cold-start)
 * with baked vertical ambient occlusion, plaster weathering, bluestone grout, glazed tile ribs,
 * cliff ink-wash strata, water caustics, cedar grain, foliage stippling, and warm lattice windows —
 * plus 5 alpha-feathered FX maps.
 */
internal class IsleProceduralTextures {
    companion object {
        private const val TAG = "IsleCraft3D"
        internal const val ATLAS_W = 128
        internal const val ATLAS_H = 64
        private const val BAND_W = ATLAS_W / 4

        private val prewarmedPixels = ConcurrentHashMap<String, IntArray>()
        private val prewarmExec = Executors.newSingleThreadExecutor { r ->
            Thread(r, "IsleTexPrewarm").apply { isDaemon = true }
        }

        /**
         * Pre-computes procedural pixel buffers off the Main thread during Application.onCreate()
         * to keep atlas synthesis off the first spatial frame when possible.
         */
        fun prewarmAsync(style: IsleStyle = IsleStyle.JIANGNAN) {
            prewarmExec.execute {
                val t0 = System.nanoTime()
                val resolved = IsleThemeResolver.resolve(style, TimeOfDay.DAY)
                for (bucket in MaterialBucket.entries) {
                    val key = "atlas_${style.id}_${bucket.id}"
                    prewarmedPixels.computeIfAbsent(key) {
                        computeBucketPixels(style, bucket, resolved.buckets.getValue(bucket))
                    }
                }
                prewarmedPixels.computeIfAbsent("fx_mist_ribbon") { computeMistPixels() }
                prewarmedPixels.computeIfAbsent("fx_sky_lantern") { computeSkyLanternPixels() }
                prewarmedPixels.computeIfAbsent("fx_radial_glow") { computeRadialGlowPixels() }
                prewarmedPixels.computeIfAbsent("fx_lotus_ripple") { computeLotusRipplePixels() }
                prewarmedPixels.computeIfAbsent("fx_layer_grid") { computeLayerGridPixels() }
                val ms = (System.nanoTime() - t0) / 1_000_000.0
                Log.i(TAG, "Background procedural texture pixel prewarm ready (style=${style.id}) in %.1f ms".format(ms))
            }
        }

        private fun hashNoise(x: Int, y: Int, seed: Int): Float {
            var h = x * 374761393 + y * 668265263 + seed * 1442695041
            h = (h xor (h ushr 13)) * 1274126177
            h = h xor (h ushr 16)
            return ((h and 0x7FFFFFFF) % 1000) / 1000f
        }

        private fun smoothNoise(fx: Float, fy: Float, seed: Int): Float {
            val x0 = kotlin.math.floor(fx.toDouble()).toInt()
            val y0 = kotlin.math.floor(fy.toDouble()).toInt()
            val tx = fx - x0
            val ty = fy - y0
            val sx = tx * tx * (3f - 2f * tx)
            val sy = ty * ty * (3f - 2f * ty)
            val n00 = hashNoise(x0, y0, seed)
            val n10 = hashNoise(x0 + 1, y0, seed)
            val n01 = hashNoise(x0, y0 + 1, seed)
            val n11 = hashNoise(x0 + 1, y0 + 1, seed)
            val nx0 = n00 + (n10 - n00) * sx
            val nx1 = n01 + (n11 - n01) * sx
            return nx0 + (nx1 - nx0) * sy
        }

        private fun fbm(fx: Float, fy: Float, seed: Int): Float =
            smoothNoise(fx, fy, seed) * 0.68f +
                smoothNoise(fx * 2.1f + 7.3f, fy * 2.1f + 3.1f, seed + 17) * 0.32f

        private fun packRgba(r: Float, g: Float, b: Float, a: Float = 1f): Int {
            val ai = (a.coerceIn(0f, 1f) * 255f + 0.5f).toInt()
            val ri = (r.coerceIn(0f, 1f) * 255f + 0.5f).toInt()
            val gi = (g.coerceIn(0f, 1f) * 255f + 0.5f).toInt()
            val bi = (b.coerceIn(0f, 1f) * 255f + 0.5f).toInt()
            return (ai shl 24) or (ri shl 16) or (gi shl 8) or bi
        }

        internal fun computeBucketPixels(
            style: IsleStyle,
            bucket: MaterialBucket,
            palette: BucketPalette,
        ): IntArray {
            val stops = palette.stops()
            val pixels = IntArray(ATLAS_W * ATLAS_H)
            val styleSeed = style.ordinal * 97 + bucket.ordinal * 31

            for (py in 0 until ATLAS_H) {
                val v = 1f - py.toFloat() / (ATLAS_H - 1)
                val rowOff = py * ATLAS_W
                for (px in 0 until ATLAS_W) {
                    val band = px / BAND_W
                    val uLocal = (px - band * BAND_W).toFloat() / (BAND_W - 1)
                    val base = stops[band]
                    var r = base.r
                    var g = base.g
                    var b = base.b
                    var alpha = 1f

                    when (bucket) {
                        MaterialBucket.WALL -> {
                            val grain = smoothNoise(uLocal * 9f, v * 15f, styleSeed + band * 11) - 0.5f
                            when (band) {
                                0 -> {
                                    val eaves = ((v - 0.60f) / 0.40f).coerceAtLeast(0f)
                                    val footing = ((0.25f - v) / 0.25f).coerceAtLeast(0f)
                                    val corner = abs(uLocal - 0.5f)*2f
                                    // Cool bounced skylight under eaves, damp limewash at the stone sill.
                                    val streak = smoothNoise(uLocal * 14f, v * 2.6f, styleSeed + 5)
                                    val damp = footing * (0.45f + 0.70f * streak)
                                    val fleck = hashNoise(px, py, styleSeed) - 0.5f
                                    val shade = 0.97f - 0.38f * eaves * eaves - 0.26f * damp -
                                        0.14f * corner * corner + grain * 0.12f + fleck * 0.04f
                                    r *= shade - 0.045f * damp
                                    g *= shade + 0.044f * eaves
                                    b *= shade + 0.15f * eaves - 0.035f * damp
                                }
                                1 -> {
                                    val rowIdx = (v * 5f).toInt()
                                    val rowFrac = (v * 5f) - rowIdx
                                    val colFrac = ((uLocal * 3f) + (rowIdx % 2) * 0.5f) % 1f
                                    val mortar = if (rowFrac < 0.08f || colFrac < 0.06f) 0.84f else 1.0f
                                    val shade = (mortar + grain * 0.08f).coerceIn(0.70f, 1.05f)
                                    r *= shade; g *= shade; b *= shade
                                }
                                2 -> {
                                    val edge = minOf(minOf(uLocal, 1f - uLocal), minOf(v, 1f - v))
                                    val bevel = when {
                                        edge < 0.071f -> 0.79f
                                        edge < 0.108f -> if (v > 0.5f) 1.09f else 0.94f
                                        else -> 1f
                                    }
                                    val veins = fbm(uLocal*4.8f, v*3.3f, styleSeed+55)
                                    val shade = bevel*(0.91f + 0.16f*veins + 0.16f*grain)
                                    r *= shade; g *= shade; b *= shade
                                }
                                else -> {
                                    val rows = 6f
                                    val cols = 4f
                                    val rowIdx = (v * rows).toInt()
                                    val rowFrac = (v * rows) - rowIdx
                                    val colPos = (uLocal * cols) + (rowIdx % 2) * 0.5f
                                    val colIdx = colPos.toInt()
                                    val colFrac = colPos - colIdx
                                    val grout = if (rowFrac < 0.09f || colFrac < 0.07f) 0.72f else 1.0f
                                    val blockVar = (hashNoise(colIdx, rowIdx, styleSeed + band * 19) - 0.5f) * 0.11f
                                    val vertAo = 0.84f + 0.18f * v
                                    val shade = (grout * vertAo + blockVar + grain * 0.08f).coerceIn(0.55f, 1.08f)
                                    r *= shade; g *= shade; b *= shade
                                }
                            }
                        }

                        MaterialBucket.ROOF -> {
                            val grain = (smoothNoise(uLocal * 8f, v * 10f, styleSeed + band * 7) - 0.5f) * 0.09f
                            if (band <= 1) {
                                val rib = 0.5f + 0.5f * cos(uLocal * 6f * 2f * PI.toFloat())
                                val row = v * 6f + 0.14f * rib
                                val rowFrac = row - row.toInt()
                                val overlapShadow = when {
                                    rowFrac < 0.20f -> 0.60f + rowFrac * 2f
                                    rowFrac > 0.88f -> 1.12f
                                    else -> 1f
                                }
                                val tile = hashNoise((uLocal * 6f + 0.5f).toInt(), row.toInt(), styleSeed) - 0.5f
                                val shade = (0.84f + 0.31f * rib + tile * 0.16f) *
                                    overlapShadow * (0.82f + 0.23f * v) + grain
                                val glaze = rib * rib * v * 0.055f
                                r = r * shade + glaze
                                g = g * shade + glaze
                                b = b * shade + glaze * 0.82f
                            } else {
                                val crown = 0.86f + 0.22f * v + grain
                                r *= crown; g *= crown; b *= crown
                            }
                        }

                        MaterialBucket.ROCK -> {
                            val strata = 0.5f + 0.5f * sin(v * 20f + fbm(uLocal * 5f, v * 4f, styleSeed) * 4.2f)
                            val rough = (fbm(uLocal * 10f, v * 14f, styleSeed + band * 13) - 0.5f) * 0.22f
                            val vertShade = 0.72f + 0.34f * v
                            val shade = (vertShade * (0.86f + 0.20f * strata) + rough).coerceIn(0.45f, 1.14f)
                            r *= shade; g *= shade; b *= shade
                            if (band == 0 && v > 0.45f) {
                                val moss = ((v - 0.45f) / 0.55f) * 0.10f * smoothNoise(uLocal * 14f, v * 14f, styleSeed + 99)
                                g = (g + moss).coerceIn(0f, 1f)
                            }
                        }

                        MaterialBucket.WATER -> {
                            if (band < 3) {
                                // Canal U measures bank clearance. Warp reflection patches in both
                                // axes so repeated triangles don't turn a wave into a ruler line.
                                val flowV = 1f - (py + 0.5f) / ATLAS_H
                                var swell = smoothNoise(uLocal * 3.2f, flowV * 4.1f, styleSeed + band) - 0.5f
                                var ripple = smoothNoise(uLocal * 6f + flowV * 2f, flowV * 11f + swell * 2.6f, styleSeed + 7)
                                // Neighboring canal cells meet at V=.94 and .06, not the atlas ends.
                                if (band == 1 && flowV > 0.72f) {
                                    val t = ((flowV - 0.72f) * 5f).coerceAtMost(1f)
                                    val blend = t * t * (3f - 2f * t)
                                    val nextV = flowV - 0.88f
                                    val nextSwell = smoothNoise(uLocal * 3.2f, nextV * 4.1f, styleSeed + band) - 0.5f
                                    val nextRipple = smoothNoise(uLocal * 6f + nextV * 2f, nextV * 11f + nextSwell * 2.6f, styleSeed + 7)
                                    swell += blend * (nextSwell - swell)
                                    ripple += blend * (nextRipple - ripple)
                                }
                                val glint = (ripple - 0.72f).coerceAtLeast(0f)
                                val shade = 0.94f + 0.18f * swell + 0.10f * ripple
                                r = r * shade + glint * 0.42f
                                g = g * shade + glint * 0.30f
                                b = b * shade + glint * 0.31f
                                if (band == 1) {
                                    val open = (uLocal * 1.44f + swell * 0.18f).coerceIn(0f, 1f)
                                    val sky = open * open * (3f - 2f * open)
                                    r = r * (0.68f + 0.32f * sky) + 0.07f * sky
                                    g *= 0.56f + 0.44f * sky
                                    b *= 0.71f + 0.29f * sky
                                }
                                alpha = if (band == 0) 0.86f else 0.93f
                            } else {
                                val foam = 0.88f + 0.16f * fbm(uLocal * 12f, v * 12f, styleSeed + 41)
                                r *= foam; g *= foam; b *= foam
                                alpha = 0.90f
                            }
                        }

                        MaterialBucket.WOOD -> {
                            val curl = smoothNoise(uLocal * 4f, v * 3f, styleSeed + band) - 0.5f
                            val fibre = smoothNoise(uLocal * 17f + curl * 2.5f, v * 2.2f, styleSeed + 21) - 0.5f
                            val edge = (1f - minOf(v, 1f - v) * 6f).coerceAtLeast(0f)
                            val shade = 0.98f - 0.20f * edge + 0.15f * curl + 0.26f * fibre
                            r *= shade
                            g *= shade + 0.08f * fibre
                            b *= shade + 0.12f * fibre
                        }

                        MaterialBucket.FOLIAGE -> {
                            val stipple = fbm(uLocal * 12f, v * 12f, styleSeed + band * 17)
                            val sunGrad = 0.54f + 0.63f * v
                            val shade = (sunGrad * (0.77f + 0.48f * stipple)).coerceIn(0.44f, 1.24f)
                            r *= shade; g *= (shade * 1.02f); b *= shade
                            if (band == 3) {
                                g += 0.27f*v*v
                                b += 0.19f*v*v
                            }
                        }

                        MaterialBucket.GLOW -> {
                            if (band <= 1) {
                                val dx = abs(uLocal - 0.5f) * 2f
                                val dy = abs(v - 0.5f) * 2f
                                val radial = (1f - 0.24f * hypot(dx, dy)).coerceIn(0.68f, 1.08f)
                                val paper = 0.96f + 0.06f * smoothNoise(uLocal * 10f, v * 10f, styleSeed)
                                val crossBar = if (abs(uLocal - 0.5f) < 0.06f || abs(v - 0.5f) < 0.06f) 0.78f else 1.0f
                                val shade = radial * paper * crossBar
                                r *= shade; g *= shade*(1.06f-0.28f*dy); b *= shade*(1.13f-0.39f*dy)
                            } else {
                                val core = 0.82f + 0.28f * sin(v * PI.toFloat())
                                val rib = if (abs((v * 5f) % 1f - 0.5f) < 0.07f) 0.84f else 1.0f
                                val shade = (core * rib).coerceIn(0.60f, 1.15f)
                                r *= shade; g *= shade; b *= shade
                            }
                        }
                    }
                    pixels[rowOff + px] = packRgba(r, g, b, alpha)
                }
            }
            return pixels
        }

        private fun computeMistPixels(): IntArray {
            val w = 128
            val h = 32
            val pixels = IntArray(w * h)
            for (y in 0 until h) {
                val v = y.toFloat() / (h - 1)
                val vFade = sin(v * PI.toFloat()).let { it * it }
                for (x in 0 until w) {
                    val u = x.toFloat() / (w - 1)
                    val uFade = sin(u * PI.toFloat()).let { it * it }
                    val puff = 0.45f + 0.55f * fbm(u * 5.5f, v * 3.0f, 307)
                    val alpha = (uFade * vFade * puff * 0.72f).coerceIn(0f, 0.80f)
                    pixels[y * w + x] = packRgba(1f, 1f, 1f, alpha)
                }
            }
            return pixels
        }

        private fun computeSkyLanternPixels(): IntArray {
            val w = 32
            val h = 64
            val pixels = IntArray(w * h)
            for (y in 0 until h) {
                val v = 1f - y.toFloat() / (h - 1)
                val rib = if (abs((v * 4f) % 1f - 0.5f) < 0.05f) 0.85f else 1.0f
                val r = (1.00f * rib).coerceIn(0f, 1f)
                val g = ((0.95f - v * 0.58f) * rib).coerceIn(0f, 1f)
                val b = ((0.64f - v * 0.54f).coerceAtLeast(0.08f) * rib).coerceIn(0f, 1f)
                for (x in 0 until w) {
                    val u = x.toFloat() / (w - 1)
                    val edgeSoft = 0.90f + 0.10f * sin(u * PI.toFloat())
                    pixels[y * w + x] = packRgba(r * edgeSoft, g * edgeSoft, b * edgeSoft, 0.94f)
                }
            }
            return pixels
        }

        private fun computeRadialGlowPixels(): IntArray {
            val size = 64
            val pixels = IntArray(size * size)
            for (y in 0 until size) {
                val dy = (y + 0.5f) / size * 2f - 1f
                for (x in 0 until size) {
                    val dx = (x + 0.5f) / size * 2f - 1f
                    val d = hypot(dx, dy)
                    val a = if (d >= 1f) 0f else exp(-d * d * 3.6f) * (1f - d)
                    pixels[y * size + x] = packRgba(1f, 0.92f, 0.74f, a.coerceIn(0f, 1f))
                }
            }
            return pixels
        }

        private fun computeLotusRipplePixels(): IntArray {
            val size = 64
            val pixels = IntArray(size * size)
            for (y in 0 until size) {
                for (x in 0 until size) {
                    val u = x.toFloat() / (size - 1)
                    val ring1 = exp(-((u - 0.72f) * 8.5f).let { it * it })
                    val ring2 = 0.45f * exp(-((u - 0.36f) * 9.0f).let { it * it })
                    val alpha = ((ring1 + ring2) * 0.92f).coerceIn(0f, 1f)
                    pixels[y * size + x] = packRgba(0.95f, 0.98f, 0.96f, alpha)
                }
            }
            return pixels
        }

        private fun computeLayerGridPixels(): IntArray {
            val size = 128
            val pixels = IntArray(size * size)
            val step = size / 10f
            for (y in 0 until size) {
                val distY = minOf(y % step, step - (y % step))
                val isBorderY = y <= 1 || y >= size - 2
                for (x in 0 until size) {
                    val distX = minOf(x % step, step - (x % step))
                    val isBorderX = x <= 1 || x >= size - 2
                    val line = distX < 0.95f || distY < 0.95f
                    val alpha = when {
                        isBorderX || isBorderY -> 0.52f
                        line -> 0.24f
                        else -> 0.03f
                    }
                    pixels[y * size + x] = packRgba(0.36f, 0.88f, 0.78f, alpha)
                }
            }
            return pixels
        }
    }

    private val styleTextures = HashMap<Pair<IsleStyle, MaterialBucket>, TextureResource>()
    val clampSampler: MaterialTextureSampler = MaterialTextureSampler().apply {
        sWrapMode = SamplerWrapMode.CLAMP_TO_EDGE
        tWrapMode = SamplerWrapMode.CLAMP_TO_EDGE
    }

    var mistTexture: TextureResource? = null
        private set
    var skyLanternTexture: TextureResource? = null
        private set
    var radialGlowTexture: TextureResource? = null
        private set
    var lotusRippleTexture: TextureResource? = null
        private set
    var layerGridTexture: TextureResource? = null
        private set

    fun initAll(initialStyle: IsleStyle = IsleStyle.JIANGNAN) {
        val t0 = System.nanoTime()
        ensureStyle(initialStyle)
        mistTexture = buildMistTexture()
        skyLanternTexture = buildSkyLanternTexture()
        radialGlowTexture = buildRadialGlowTexture()
        lotusRippleTexture = buildLotusRippleTexture()
        layerGridTexture = buildLayerGridTexture()
        val elapsedMs = (System.nanoTime() - t0) / 1_000_000.0
        Log.i(TAG, "Procedural 2D PBR texture library ready: style=${initialStyle.id} (7 atlases + 5 FX) in %.1f ms".format(elapsedMs))
    }

    private fun ensureStyle(style: IsleStyle) {
        if (styleTextures.containsKey(style to MaterialBucket.WALL)) return
        val t0 = System.nanoTime()
        val resolved = IsleThemeResolver.resolve(style, TimeOfDay.DAY)
        for (bucket in MaterialBucket.entries) {
            val palette = resolved.buckets.getValue(bucket)
            styleTextures[style to bucket] = buildBucketAtlas(style, bucket, palette)
        }
        val elapsedMs = (System.nanoTime() - t0) / 1_000_000.0
        Log.i(TAG, "Lazy procedural PBR atlases built for style=${style.id} (7x ${ATLAS_W}x${ATLAS_H}) in %.1f ms".format(elapsedMs))
    }

    fun bucketParam(style: IsleStyle, bucket: MaterialBucket): MaterialTextureParameter? {
        ensureStyle(style)
        return styleTextures[style to bucket]?.let { MaterialTextureParameter(it, clampSampler, 0) }
    }

    fun bucketTexture(style: IsleStyle, bucket: MaterialBucket): TextureResource? {
        ensureStyle(style)
        return styleTextures[style to bucket]
    }

    fun disposeAll() {
        fun closeSafe(tex: TextureResource?) {
            try {
                if (tex != null && tex.valid) tex.close()
            } catch (e: Exception) {
                Log.e(TAG, "Error closing procedural texture", e)
            }
        }
        for (tex in styleTextures.values) closeSafe(tex)
        styleTextures.clear()
        closeSafe(mistTexture); mistTexture = null
        closeSafe(skyLanternTexture); skyLanternTexture = null
        closeSafe(radialGlowTexture); radialGlowTexture = null
        closeSafe(lotusRippleTexture); lotusRippleTexture = null
        closeSafe(layerGridTexture); layerGridTexture = null
    }

    private fun createGlobalTexture(name: String, bitmap: Bitmap): TextureResource {
        val opt = TextureCreateOption().apply {
            this.name = name
            colorSpace = TextureColorSpace.SRGB
            mipmapMode = TextureMipmapMode.GENERATE_ALL
        }
        return TextureResource.create(bitmap, opt).apply { toGlobal() }
    }

    private fun createTextureFromPixels(name: String, pixels: IntArray, w: Int, h: Int): TextureResource {
        val bmp = Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888)
        return try {
            createGlobalTexture(name, bmp)
        } finally {
            bmp.recycle()
        }
    }

    private fun buildBucketAtlas(
        style: IsleStyle,
        bucket: MaterialBucket,
        palette: BucketPalette,
    ): TextureResource {
        val key = "atlas_${style.id}_${bucket.id}"
        val pixels = prewarmedPixels.computeIfAbsent(key) { computeBucketPixels(style, bucket, palette) }
        return createTextureFromPixels(key, pixels, ATLAS_W, ATLAS_H)
    }

    private fun buildMistTexture(): TextureResource {
        val pixels = prewarmedPixels.computeIfAbsent("fx_mist_ribbon") { computeMistPixels() }
        return createTextureFromPixels("fx_mist_ribbon", pixels, 128, 32)
    }

    private fun buildSkyLanternTexture(): TextureResource {
        val pixels = prewarmedPixels.computeIfAbsent("fx_sky_lantern") { computeSkyLanternPixels() }
        return createTextureFromPixels("fx_sky_lantern", pixels, 32, 64)
    }

    private fun buildRadialGlowTexture(): TextureResource {
        val pixels = prewarmedPixels.computeIfAbsent("fx_radial_glow") { computeRadialGlowPixels() }
        return createTextureFromPixels("fx_radial_glow", pixels, 64, 64)
    }

    private fun buildLotusRippleTexture(): TextureResource {
        val pixels = prewarmedPixels.computeIfAbsent("fx_lotus_ripple") { computeLotusRipplePixels() }
        return createTextureFromPixels("fx_lotus_ripple", pixels, 64, 64)
    }

    private fun buildLayerGridTexture(): TextureResource {
        val pixels = prewarmedPixels.computeIfAbsent("fx_layer_grid") { computeLayerGridPixels() }
        return createTextureFromPixels("fx_layer_grid", pixels, 128, 128)
    }
}
