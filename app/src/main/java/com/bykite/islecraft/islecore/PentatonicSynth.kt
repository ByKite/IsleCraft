package com.bykite.islecraft.islecore

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

object PentatonicSynth {
    const val SAMPLE_RATE = 44100
    private val scale = doubleArrayOf(261.626, 293.665, 329.628, 391.995, 440.0)

    fun peakAbs(samples: FloatArray): Float = samples.fold(0f) { peak, v -> maxOf(peak, abs(v)) }

    fun synthesizeFloat(cue: SoundCue, sampleRate: Int = SAMPLE_RATE): FloatArray {
        require(sampleRate in 8000..384000)
        val duration = when (cue) {
            SoundCue.STONE_TAP, SoundCue.ERASE_SOFT -> 0.14
            SoundCue.WATER_DROP, SoundCue.ROOF_EAVE -> 0.26
            SoundCue.WILLOW_RUSTLE, SoundCue.WATERFALL_SPLASH -> 0.38
            SoundCue.CARD_UNLOCK_CHORD -> 0.82
            else -> 0.56
        }
        val samples = FloatArray((duration * sampleRate).roundToInt())
        // Damped resonators: pitch is a scale degree; bend models a rising bubble tone.
        fun strike(degree: Int, decay: Double, gain: Double = 1.0, delay: Double = 0.0,
                   partial: Double = 2.01, bend: Double = 0.0) {
            val frequency = scale[degree % 5] * (1 shl (degree / 5))
            val start = (delay * sampleRate).roundToInt()
            for (i in start until samples.size) {
                val t = (i - start).toDouble() / sampleRate
                val phase = 2 * PI * frequency * t * (1 + bend * t)
                val envelope = gain * (1 - exp(-700 * t)) * exp(-decay * t)
                samples[i] += (envelope * (sin(phase) + 0.35 * sin(phase * partial) * exp(-22 * t))).toFloat()
            }
        }
        fun noise(gain: Double, smoothing: Double, decay: Double) {
            val random = Random(73)
            var filtered = 0.0
            for (i in samples.indices) {
                filtered += smoothing * (random.nextDouble(-1.0, 1.0) - filtered)
                val t = i.toDouble() / sampleRate
                samples[i] += (filtered * gain * exp(-decay * t) * (1 + 0.28 * sin(53 * t))).toFloat()
            }
        }
        when (cue) {
            SoundCue.STONE_TAP -> {
                strike(3, 42.0, partial = 3.72)
                noise(0.42, 0.8, 110.0)
            }
            SoundCue.BRIDGE_CHORD -> {
                strike(0, 7.0)
                strike(3, 8.0, 0.8, 0.025)
                strike(7, 9.0, 0.5, 0.05)
            }
            SoundCue.WATER_DROP -> strike(6, 21.0, bend = 2.3)
            SoundCue.PAVILION_CHIME -> strike(9, 6.0, partial = 2.71)
            SoundCue.ROOF_EAVE -> {
                strike(2, 28.0, partial = 3.1)
                strike(4, 31.0, 0.7, 0.054)
            }
            SoundCue.WATERFALL_SPLASH -> {
                noise(1.0, 0.65, 8.0)
                strike(3, 17.0, 0.22, bend = 1.8)
            }
            SoundCue.WILLOW_RUSTLE -> {
                noise(1.0, 0.09, 4.0)
                strike(1, 10.0, 0.05)
            }
            SoundCue.NIGHT_WINDCHIME -> {
                strike(10, 9.0, partial = 2.56)
                strike(8, 8.0, 0.65, 0.13, 2.56)
            }
            SoundCue.CARD_UNLOCK_CHORD -> listOf(0, 2, 3, 5, 8).forEachIndexed { i, degree ->
                strike(degree, 5.4, delay = i * 0.065)
            }
            SoundCue.ERASE_SOFT -> {
                noise(1.0, 0.12, 19.0)
                strike(0, 26.0, 0.17, bend = -1.6)
            }
        }
        for (i in samples.indices) {
            val attack = i / (sampleRate * 0.006)
            val release = (samples.lastIndex - i) / (sampleRate * 0.04)
            val x = minOf(attack, release, 1.0)
            samples[i] *= (x * x * (3 - 2 * x)).toFloat()
        }
        val gain = 0.68f / peakAbs(samples).coerceAtLeast(1e-6f)
        for (i in samples.indices) samples[i] *= gain
        return samples
    }

    fun synthesizePcm16(cue: SoundCue, sampleRate: Int = SAMPLE_RATE): ShortArray {
        val samples = synthesizeFloat(cue, sampleRate)
        return ShortArray(samples.size) { (samples[it] * Short.MAX_VALUE).roundToInt().toShort() }
    }

    private val comboMelody = intArrayOf(0, 1, 2, 3, 4, 5, 4, 2)

    /**
     * Melodic pentatonic overload with layer-height pitch mapping, warm 3rd-harmonic chime,
     * and pure-Kotlin 2-tap early-reflection comb reverb (37 ms + 71 ms) for spatial warmth.
     */
    fun synthesizeFloat(
        cue: SoundCue,
        layerY: Int,
        comboStep: Int,
        sampleRate: Int = SAMPLE_RATE,
    ): FloatArray {
        require(sampleRate in 8000..384000)
        val clampedLayer = layerY.coerceIn(0, IsleSpec.GRID_H - 1)
        val melodyShift = comboMelody[comboStep.coerceAtLeast(0) % comboMelody.size]
        val layerLift = clampedLayer / 2
        val baseDuration = when (cue) {
            SoundCue.STONE_TAP, SoundCue.ERASE_SOFT -> 0.22
            SoundCue.WATER_DROP, SoundCue.ROOF_EAVE -> 0.34
            SoundCue.WILLOW_RUSTLE, SoundCue.WATERFALL_SPLASH -> 0.44
            SoundCue.CARD_UNLOCK_CHORD -> 0.90
            else -> 0.64
        }
        val samples = FloatArray((baseDuration * sampleRate).roundToInt())

        fun strike(
            degree: Int,
            decay: Double,
            gain: Double = 1.0,
            delay: Double = 0.0,
            partial: Double = 2.01,
            bend: Double = 0.0,
        ) {
            val safeDeg = degree.coerceIn(0, 14)
            val frequency = scale[safeDeg % 5] * (1 shl (safeDeg / 5))
            val start = (delay * sampleRate).roundToInt().coerceIn(0, samples.lastIndex)
            for (i in start until samples.size) {
                val t = (i - start).toDouble() / sampleRate
                val phase = 2 * PI * frequency * t * (1 + bend * t)
                val envelope = gain * (1 - exp(-680 * t)) * exp(-decay * t)
                val body = sin(phase) +
                    0.34 * sin(phase * partial) * exp(-22 * t) +
                    0.14 * sin(phase * 3.0) * exp(-36 * t)
                samples[i] += (envelope * body).toFloat()
            }
        }

        fun noise(gain: Double, smoothing: Double, decay: Double) {
            val random = Random(73 + clampedLayer * 13 + comboStep)
            var filtered = 0.0
            for (i in samples.indices) {
                filtered += smoothing * (random.nextDouble(-1.0, 1.0) - filtered)
                val t = i.toDouble() / sampleRate
                samples[i] += (filtered * gain * exp(-decay * t) * (1 + 0.25 * sin(53 * t))).toFloat()
            }
        }

        when (cue) {
            SoundCue.STONE_TAP -> {
                strike(2 + melodyShift + layerLift, 32.0, partial = 3.52)
                noise(0.36, 0.78, 105.0)
            }
            SoundCue.BRIDGE_CHORD -> {
                strike(0 + layerLift, 6.5)
                strike(3 + layerLift, 7.5, 0.82, 0.028)
                strike(7 + layerLift, 8.5, 0.56, 0.056)
            }
            SoundCue.WATER_DROP -> strike(5 + melodyShift + layerLift, 19.0, bend = 2.15)
            SoundCue.PAVILION_CHIME -> {
                strike(8 + layerLift, 5.8, partial = 2.71)
                strike(10 + layerLift, 7.2, 0.45, 0.055, partial = 2.71)
            }
            SoundCue.ROOF_EAVE -> {
                strike(2 + (melodyShift % 4) + layerLift, 24.0, partial = 3.05)
                strike(4 + (melodyShift % 4) + layerLift, 27.0, 0.72, 0.052)
            }
            SoundCue.WATERFALL_SPLASH -> {
                noise(0.95, 0.62, 7.2)
                strike(3 + layerLift, 15.0, 0.26, bend = 1.65)
            }
            SoundCue.WILLOW_RUSTLE -> {
                noise(0.95, 0.09, 3.8)
                strike(1 + layerLift, 9.5, 0.08)
            }
            SoundCue.NIGHT_WINDCHIME -> {
                strike(10, 8.2, partial = 2.56)
                strike(8, 7.6, 0.68, 0.12, 2.56)
                strike(12, 9.0, 0.42, 0.24, 2.56)
            }
            SoundCue.CARD_UNLOCK_CHORD -> listOf(0, 2, 3, 5, 8).forEachIndexed { i, degree ->
                strike(degree + (layerLift / 2), 5.0, delay = i * 0.068)
            }
            SoundCue.ERASE_SOFT -> {
                noise(0.92, 0.12, 18.0)
                strike(0, 24.0, 0.18, bend = -1.5)
            }
        }

        // Pure Kotlin 2-tap early-reflection comb reverb (37 ms + 71 ms, feedback 0.22)
        val d1 = (0.037 * sampleRate).roundToInt().coerceAtLeast(1)
        val d2 = (0.071 * sampleRate).roundToInt().coerceAtLeast(1)
        val wet = FloatArray(samples.size)
        for (i in samples.indices) {
            var r = 0f
            if (i >= d1) r += samples[i - d1] * 0.55f + wet[i - d1] * 0.22f
            if (i >= d2) r += samples[i - d2] * 0.35f + wet[i - d2] * 0.22f
            wet[i] = r
        }
        for (i in samples.indices) {
            samples[i] = samples[i] + wet[i] * 0.24f
        }

        // Smooth Hermite attack/release gate preventing clicks
        for (i in samples.indices) {
            val attack = i / (sampleRate * 0.006)
            val release = (samples.lastIndex - i) / (sampleRate * 0.045)
            val x = minOf(attack, release, 1.0)
            samples[i] *= (x * x * (3 - 2 * x)).toFloat()
        }
        val peak = peakAbs(samples).coerceAtLeast(1e-6f)
        val gain = 0.68f / peak
        for (i in samples.indices) {
            val v = samples[i] * gain
            samples[i] = if (v.isFinite()) v.coerceIn(-0.92f, 0.92f) else 0f
        }
        return samples
    }

    fun synthesizePcm16(
        cue: SoundCue,
        layerY: Int,
        comboStep: Int,
        sampleRate: Int = SAMPLE_RATE,
    ): ShortArray {
        val samples = synthesizeFloat(cue, layerY, comboStep, sampleRate)
        return ShortArray(samples.size) { (samples[it] * Short.MAX_VALUE).roundToInt().toShort() }
    }
}
