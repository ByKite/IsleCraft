package com.bykite.islecraft.audio

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.SystemClock
import android.util.Log
import com.bykite.islecraft.islecore.PentatonicSynth
import com.bykite.islecraft.islecore.SoundCue
import java.util.concurrent.Executors

/**
 * Pure-Kotlin pentatonic spatial audio player with bounded LRU waveform cache,
 * async pre-warming, melodic layer+combo phrasing, critical-chord protection,
 * and automatic transient AudioTrack recovery (up to 3 consecutive retries).
 */
object IsleSoundEngine {
    private const val TAG = "IsleSoundEngine"
    private const val MAX_CACHE_ENTRIES = 32
    private const val MAX_CONSECUTIVE_ERRORS = 3

    private data class CacheKey(val cue: SoundCue, val layerBand: Int, val comboMod: Int)

    private val worker = Executors.newSingleThreadExecutor { job -> Thread(job, TAG).apply { isDaemon = true } }
    private val cache = object : LinkedHashMap<CacheKey, ShortArray>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<CacheKey, ShortArray>?): Boolean =
            size > MAX_CACHE_ENTRIES
    }
    private var track: AudioTrack? = null
    private var consecutiveErrors = 0
    private var unavailable = false
    @Volatile private var generation = 0L
    @Volatile private var criticalUntilMs = 0L

    @Volatile
    var muted = false
        @Synchronized set(value) {
            field = value
            if (value) {
                generation++
                criticalUntilMs = 0L
                worker.execute {
                    try {
                        track?.pause()
                        track?.flush()
                    } catch (e: RuntimeException) {
                        handleTransientError(e)
                    }
                }
            }
        }

    /**
     * Pre-synthesizes the top 3 interactive cues on the audio worker during cold start
     * so the very first voxel tap plays with zero waveform generation delay.
     */
    fun warmUp() {
        worker.execute {
            try {
                for (cue in listOf(SoundCue.STONE_TAP, SoundCue.BRIDGE_CHORD, SoundCue.WATER_DROP)) {
                    val key = CacheKey(cue, 0, 0)
                    cache.getOrPut(key) { PentatonicSynth.synthesizePcm16(cue, layerY = 1, comboStep = 0) }
                }
            } catch (e: RuntimeException) {
                Log.i(TAG, "Audio warmup skipped: ${e.message}")
            }
        }
    }

    @Synchronized
    fun play(cue: SoundCue) {
        val isCritical = cue == SoundCue.CARD_UNLOCK_CHORD || cue == SoundCue.BRIDGE_CHORD
        play(cue = cue, layerY = 1, comboStep = 0, critical = isCritical)
    }

    @Synchronized
    fun play(
        cue: SoundCue,
        layerY: Int,
        comboStep: Int,
        critical: Boolean = (cue == SoundCue.CARD_UNLOCK_CHORD || cue == SoundCue.BRIDGE_CHORD),
    ) {
        if (muted) return
        val nowMs = SystemClock.uptimeMillis()
        // Never allow a rapid minor stone tap to cut off a triumph chord mid-arpeggio
        if (!critical && nowMs < criticalUntilMs) return
        if (critical) {
            criticalUntilMs = nowMs + if (cue == SoundCue.CARD_UNLOCK_CHORD) 420L else 240L
        }
        val ticket = ++generation
        val layerBand = layerY.coerceIn(0, 5) / 2
        val comboMod = comboStep.coerceAtLeast(0) % 8
        worker.execute {
            if (ticket != generation || unavailable) return@execute
            try {
                val key = CacheKey(cue, layerBand, comboMod)
                val pcm = cache.getOrPut(key) {
                    PentatonicSynth.synthesizePcm16(cue, layerY = layerBand * 2, comboStep = comboMod)
                }
                if (ticket != generation) return@execute
                val output = track ?: createTrack().also { track = it }
                if (output.playState != AudioTrack.PLAYSTATE_PLAYING) output.play()
                var offset = 0
                while (offset < pcm.size && ticket == generation) {
                    val n = output.write(pcm, offset, minOf(512, pcm.size - offset), AudioTrack.WRITE_BLOCKING)
                    check(n > 0) { "AudioTrack.write: $n" }
                    offset += n
                }
                consecutiveErrors = 0
            } catch (e: RuntimeException) {
                handleTransientError(e)
            }
        }
    }

    private fun createTrack(): AudioTrack {
        val rate = PentatonicSynth.SAMPLE_RATE
        val channel = AudioFormat.CHANNEL_OUT_MONO
        val encoding = AudioFormat.ENCODING_PCM_16BIT
        val bytes = AudioTrack.getMinBufferSize(rate, channel, encoding)
        check(bytes > 0) { "Audio output unavailable" }
        return AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_GAME)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build(),
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setSampleRate(rate)
                    .setChannelMask(channel)
                    .setEncoding(encoding)
                    .build(),
            )
            .setBufferSizeInBytes(bytes)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
    }

    private fun handleTransientError(e: RuntimeException) {
        consecutiveErrors++
        closeTrack()
        if (consecutiveErrors >= MAX_CONSECUTIVE_ERRORS) {
            unavailable = true
            Log.i(TAG, "Audio disabled after $consecutiveErrors errors: ${e.message}")
        } else {
            Log.i(TAG, "Transient audio error ($consecutiveErrors/$MAX_CONSECUTIVE_ERRORS), will recover: ${e.message}")
        }
    }

    private fun closeTrack() {
        try {
            track?.release()
        } catch (e: RuntimeException) {
            Log.i(TAG, "Audio release: ${e.message}")
        } finally {
            track = null
        }
    }

    @Synchronized
    fun release() {
        generation++
        criticalUntilMs = 0L
        worker.execute {
            closeTrack()
            cache.clear()
            consecutiveErrors = 0
            unavailable = false
        }
    }
}
