package com.bykite.islecraft.islecore

/** One admission decision for the process, shared by the stage and restored panels. */
internal class SceneStartup(totalBytes: Long = 0, startedAtMs: Long = 0) {
    // A small device may still have ample free RAM just before the system's spatial
    // compositor starts. Avoid overlapping its first buffers with our 3D surface.
    // The compositor pressure outlived an eight-second delay at 59.5 s uptime.
    // Share a boot-relative deadline instead of restarting the delay on each launch.
    private val deferUntil = if (totalBytes in 1..4096L * MIB && startedAtMs < 90_000L)
        minOf(90_000L, startedAtMs + 32_000L) else 0L

    // On a 3 GiB device even a healthy first sample can precede the SDK allocation.
    private val constrained = totalBytes in 1..3200L * MIB
    private val settleUntil = if (constrained) maxOf(deferUntil, startedAtMs + 8_000L) else deferUntil
    val monitorSwap = settleUntil > 0L
    private var sawSwapPressure = false
    private var waitingSince = -1L
    private var healthySince = -1L
    var admitted = false
        private set

    // Headroom is ActivityManager.availMem minus its low-memory threshold. The SDK
    // itself starts between these checks, so reserve less once it has attached.
    fun canPrewarm(lowMemory: Boolean, headroom: Long) = settleUntil == 0L && !lowMemory && headroom >= 512L * MIB

    fun pause() {
        sawSwapPressure = false
        waitingSince = -1L
        healthySince = -1L
    }

    fun canMount(nowMs: Long, lowMemory: Boolean, headroom: Long, lowSwap: Boolean = false): Boolean {
        if (admitted) return true
        if (nowMs < settleUntil) return false
        val reserve = if (constrained) 384L else 256L
        if (lowSwap) sawSwapPressure = true
        val healthy = !lowMemory && !lowSwap && headroom >= reserve * MIB
        if (waitingSince < 0 && (constrained || !healthy)) waitingSince = nowMs
        if (!healthy) healthySince = -1L else if (healthySince < 0) healthySince = nowMs
        val stableMs = if (constrained || sawSwapPressure) 2_000L else POLL_MS
        val limit = if (sawSwapPressure) 24_000L else MAX_WAIT_MS
        admitted = waitingSince < 0 || nowMs - waitingSince >= limit ||
            (healthySince >= 0 && nowMs - healthySince >= stableMs)
        return admitted
    }

    companion object {
        // A 10% free swap watermark triggered foreground kills while RAM still looked
        // healthy. Reserve another 15% for the renderer. A missing counter is unknown.
        fun lowSwap(lines: Sequence<String>): Boolean {
            var total = 0L
            for (line in lines) {
                if (line.startsWith("SwapTotal:")) total = kib(line) ?: return false
                if (line.startsWith("SwapFree:")) {
                    val free = kib(line) ?: return false
                    return total > 0 && free in 0 until total / 4
                }
            }
            return false
        }

        private fun kib(line: String) = line.substringAfter(':').substringBefore("kB").trim().toLongOrNull()
        private const val MIB = 1024L * 1024L
        const val POLL_MS = 250L
        const val MAX_WAIT_MS = 8_000L
    }
}
