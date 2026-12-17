package com.bykite.islecraft.islecore

/** One admission decision for the process, shared by the stage and restored panels. */
internal class SceneStartup(totalBytes: Long = 0, startedAtMs: Long = 0) {
    // A small device may still have ample free RAM just before the system's spatial
    // compositor starts. Avoid overlapping its first buffers with our 3D surface.
    private val deferUntil = if (totalBytes in 1..4096L * MIB && startedAtMs < 90_000L)
        startedAtMs + 8_000L else 0L

    private var waitingSince = -1L
    private var healthySince = -1L
    var admitted = false
        private set

    // Headroom is ActivityManager.availMem minus its low-memory threshold. The SDK
    // itself starts between these checks, so reserve less once it has attached.
    fun canPrewarm(lowMemory: Boolean, headroom: Long) = deferUntil == 0L && !lowMemory && headroom >= 512L * MIB

    fun pause() {
        waitingSince = -1L
        healthySince = -1L
    }

    fun canMount(nowMs: Long, lowMemory: Boolean, headroom: Long): Boolean {
        if (admitted) return true
        if (nowMs < deferUntil) return false
        val healthy = !lowMemory && headroom >= 256L * MIB
        if (!healthy) {
            if (waitingSince < 0) waitingSince = nowMs
            healthySince = -1L
        } else if (healthySince < 0) {
            healthySince = nowMs
        }
        admitted = waitingSince < 0 || nowMs - waitingSince >= MAX_WAIT_MS ||
            (healthySince >= 0 && nowMs - healthySince >= POLL_MS)
        return admitted
    }

    companion object {
        private const val MIB = 1024L * 1024L
        const val POLL_MS = 250L
        const val MAX_WAIT_MS = 8_000L
    }
}
