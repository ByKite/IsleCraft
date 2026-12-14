package com.bykite.islecraft.perf

import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Choreographer
import java.util.Locale

data class FrameIntervalSnapshot(
    val sampleCount: Int,
    val avgMs: Double,
    val p95Ms: Double,
    val maxMs: Double,
    val estimatedHz: Double,
    val jankOver16Ms: Int,
    val severeOver33Ms: Int,
)

/**
 * Zero-allocation UI thread Choreographer frame-interval sampler.
 * Measures real Android UI frame intervals (`ui_frame_interval_ms`) in a fixed ring buffer
 * without claiming headset compositor FPS.
 */
object IsleFrameMonitor {
    private const val TAG = "IsleCraftPerf"
    private const val CAPACITY = 1024

    private val mainHandler = Handler(Looper.getMainLooper())
    private val ringMs = FloatArray(CAPACITY)
    private var writePos = 0
    private var filled = 0
    private var totalFrames = 0L
    private var jank16 = 0
    private var severe33 = 0
    private var lastFrameNs = 0L
    @Volatile private var running = false

    private val callback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (!running) return
            if (lastFrameNs != 0L) {
                val dtMs = (frameTimeNanos - lastFrameNs) / 1_000_000f
                if (dtMs in 0.5f..500f) {
                    synchronized(ringMs) {
                        ringMs[writePos] = dtMs
                        writePos = (writePos + 1) % CAPACITY
                        if (filled < CAPACITY) filled++
                        totalFrames++
                        if (dtMs > 16.7f) jank16++
                        if (dtMs > 33.4f) severe33++
                    }
                }
            }
            lastFrameNs = frameTimeNanos
            Choreographer.getInstance().postFrameCallback(this)
        }
    }

    fun start() {
        mainHandler.post {
            if (running) return@post
            running = true
            lastFrameNs = 0L
            Choreographer.getInstance().postFrameCallback(callback)
        }
    }

    fun stop() {
        mainHandler.post {
            if (!running) return@post
            running = false
            lastFrameNs = 0L
            Choreographer.getInstance().removeFrameCallback(callback)
        }
    }

    fun reset() {
        synchronized(ringMs) {
            writePos = 0
            filled = 0
            totalFrames = 0L
            jank16 = 0
            severe33 = 0
            lastFrameNs = 0L
        }
    }

    fun snapshot(): FrameIntervalSnapshot {
        val copy: FloatArray
        val j16: Int
        val j33: Int
        synchronized(ringMs) {
            if (filled == 0) {
                return FrameIntervalSnapshot(0, 0.0, 0.0, 0.0, 0.0, 0, 0)
            }
            copy = FloatArray(filled) { ringMs[it] }
            j16 = jank16
            j33 = severe33
        }
        copy.sort()
        var sum = 0.0
        for (v in copy) sum += v
        val avg = sum / copy.size
        val p95 = copy[((copy.size - 1) * 0.95).toInt().coerceIn(0, copy.lastIndex)].toDouble()
        val max = copy.last().toDouble()
        val hz = if (avg > 0.01) 1000.0 / avg else 0.0
        return FrameIntervalSnapshot(
            sampleCount = copy.size,
            avgMs = avg,
            p95Ms = p95,
            maxMs = max,
            estimatedHz = hz,
            jankOver16Ms = j16,
            severeOver33Ms = j33,
        )
    }

    fun logSnapshot(scenario: String = "live"): FrameIntervalSnapshot {
        val snap = snapshot()
        Log.i(
            TAG,
            String.format(
                Locale.US,
                "event=ui_frame_stats scenario=%s n=%d avg_ms=%.2f p95_ms=%.2f max_ms=%.2f est_hz=%.1f jank16=%d severe33=%d",
                scenario, snap.sampleCount, snap.avgMs, snap.p95Ms, snap.maxMs,
                snap.estimatedHz, snap.jankOver16Ms, snap.severeOver33Ms,
            ),
        )
        return snap
    }
}
