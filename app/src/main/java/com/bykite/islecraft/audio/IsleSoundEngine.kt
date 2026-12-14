package com.bykite.islecraft.audio

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.util.Log
import com.bykite.islecraft.islecore.PentatonicSynth
import com.bykite.islecraft.islecore.SoundCue
import java.util.concurrent.Executors

object IsleSoundEngine {
    private const val TAG = "IsleSoundEngine"
    private val worker = Executors.newSingleThreadExecutor { job -> Thread(job, TAG).apply { isDaemon = true } }
    private val cache = mutableMapOf<SoundCue, ShortArray>()
    private var track: AudioTrack? = null
    private var unavailable = false
    @Volatile private var generation = 0L

    @Volatile
    var muted = false
        @Synchronized set(value) {
            field = value
            if (value) {
                generation++
                worker.execute {
                    try {
                        track?.pause()
                        track?.flush()
                    } catch (e: RuntimeException) {
                        disable(e)
                    }
                }
            }
        }

    @Synchronized
    fun play(cue: SoundCue) {
        if (muted) return
        val ticket = ++generation
        worker.execute {
            if (ticket != generation || unavailable) return@execute
            try {
                val pcm = cache.getOrPut(cue) { PentatonicSynth.synthesizePcm16(cue) }
                if (ticket != generation) return@execute
                val output = track ?: createTrack().also { track = it }
                if (output.playState != AudioTrack.PLAYSTATE_PLAYING) output.play()
                var offset = 0
                while (offset < pcm.size && ticket == generation) {
                    val n = output.write(pcm, offset, minOf(512, pcm.size - offset), AudioTrack.WRITE_BLOCKING)
                    check(n > 0) { "AudioTrack.write: $n" }
                    offset += n
                }
            } catch (e: RuntimeException) {
                disable(e)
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
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_GAME)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
            .setAudioFormat(AudioFormat.Builder().setSampleRate(rate).setChannelMask(channel).setEncoding(encoding).build())
            .setBufferSizeInBytes(bytes).setTransferMode(AudioTrack.MODE_STREAM).build()
    }

    private fun disable(e: RuntimeException) {
        unavailable = true
        Log.i(TAG, "Audio disabled: ${e.message}")
        closeTrack()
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
        worker.execute {
            closeTrack()
            cache.clear()
            unavailable = false
        }
    }
}
