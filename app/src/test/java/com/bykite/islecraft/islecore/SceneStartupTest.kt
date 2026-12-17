package com.bykite.islecraft.islecore

import org.junit.Assert.*
import org.junit.Test

class SceneStartupTest {
    private val mb = 1024L * 1024
    private val free = 1024L * mb

    @Test fun stableDeviceMountsImmediatelyAndDoesNotGateReopenedWindows() {
        val gate = SceneStartup()
        assertTrue(gate.canPrewarm(false, free))
        assertTrue(gate.canMount(0, false, free))
        assertTrue(gate.canMount(50, true, 0))
    }

    @Test fun lowMemoryOrNarrowHeadroomSkipEarlyWorkersAndRequireStableRecovery() {
        val gate = SceneStartup()
        assertFalse(gate.canPrewarm(true, free))
        assertFalse(gate.canPrewarm(false, 80 * mb))
        assertFalse(gate.canMount(100, true, free))
        assertFalse(gate.canMount(200, false, free))
        // Another window observing the same instant cannot count as a second sample.
        assertFalse(gate.canMount(200, false, free))
        assertFalse(gate.canMount(450, false, -1))
        assertFalse(gate.canMount(700, false, free))
        assertTrue(gate.canMount(1000, false, free))
    }

    @Test fun backgroundTimeDoesNotSpendTheNextVisibleWindowsWaitBudget() {
        val gate = SceneStartup()
        assertFalse(gate.canMount(100, true, 0))
        gate.pause()
        assertFalse(gate.canMount(60_000, true, 0))
        assertTrue(gate.canMount(60_000 + SceneStartup.MAX_WAIT_MS, true, 0))
        gate.pause()
        assertTrue(gate.canMount(100_000, true, 0))
    }

    @Test fun bootSpikeCanKillEvenWithAnInitiallyHealthySample() {
        val gate = SceneStartup(3072 * mb, 58_000)
        assertFalse(gate.canPrewarm(false, 849 * mb))
        assertFalse(gate.canMount(61_000,false, 849 * mb))
        assertFalse(gate.canMount(64_000,false, 256 * mb))
        assertFalse(gate.canMount(66_000, false, 873 * mb))
        assertFalse(gate.canMount(75_000, false, 350 * mb))
        assertFalse(gate.canMount(90_000, true, 0))
        assertFalse(gate.canMount(91_000, false, 350 * mb))
        assertFalse(gate.canMount(91_250, false, 350 * mb))
        assertTrue(gate.canMount(98_000, false, 350 * mb))
        assertTrue(SceneStartup(6144 * mb, 58_000).canPrewarm(false, free))
        assertTrue(SceneStartup(3584 * mb, 99_000).canMount(99_001,false, free))
    }

    @Test fun bootWaitIsBoundedAndDoesNotRestartForALateLaunch() {
        val gate = SceneStartup(3584 * mb, 59_511)
        assertFalse(gate.canMount(67_511, false, 600 * mb))
        assertFalse(gate.canMount(80_000, false, 600 * mb))
        assertTrue(gate.canMount(90_000, false, 600 * mb))
        assertTrue(SceneStartup(4096 * mb, 89_000).canMount(90_000, false, free))
        assertTrue(SceneStartup(3584 * mb, 0).canMount(32_000, false, free))
    }

    @Test fun smallDeviceRequiresSustainedHeadroomAfterSpatialStartup() {
        val gate = SceneStartup(2971 * mb, 114_959)
        assertFalse(gate.canPrewarm(false, 832 * mb))
        assertFalse(gate.canMount(115_000, false, 832 * mb))
        assertFalse(gate.canMount(123_000, false, 500 * mb))
        assertFalse(gate.canMount(124_000, false, 350 * mb))
        assertFalse(gate.canMount(124_500, false, 500 * mb))
        assertFalse(gate.canMount(125_500, false, 500 * mb))
        assertTrue(gate.canMount(126_500, false, 500 * mb))
        assertTrue(gate.canMount(127_000, true, 0))
    }

    @Test fun ampleRamDoesNotMaskShrinkingSwapDuringBoot() {
        val gate = SceneStartup(2971 * mb, 120_446)
        val low = SceneStartup.lowSwap(sequenceOf("SwapTotal: 2282280 kB", "SwapFree: 387192 kB"))
        assertTrue(low)
        assertFalse(gate.canMount(128_500, false, 760 * mb, low))
        assertFalse(gate.canMount(138_500, false, 760 * mb, low))
        assertFalse(gate.canMount(139_000, false, 760 * mb, false))
        assertTrue(gate.canMount(141_000, false, 760 * mb, false))
        assertFalse(SceneStartup.lowSwap(emptySequence()))
        assertFalse(SceneStartup.lowSwap(sequenceOf("SwapTotal: 0 kB", "SwapFree: 0 kB")))
        assertFalse(SceneStartup.lowSwap(sequenceOf("SwapTotal: 2282280 kB", "SwapFree: 890000 kB")))
    }

    @Test fun swapWaitIsBoundedAndPausesWithTheWindow() {
        val gate = SceneStartup(3411 * mb, 59_511)
        assertTrue(gate.monitorSwap)
        assertFalse(SceneStartup(6144 * mb, 59_511).monitorSwap)
        assertFalse(gate.canMount(90_000, false, free, true))
        gate.pause()
        assertFalse(gate.canMount(120_000, false, free, true))
        assertTrue(gate.canMount(144_000, false, free, true))
    }

    @Test fun memoryDropAfterSdkRegistrationCannotBlockApplicationForever() {
        val gate = SceneStartup()
        assertTrue(gate.canPrewarm(false, free))
        assertFalse(gate.canMount(10_000, false, 80 * mb))
        assertFalse(gate.canMount(10_000 + SceneStartup.MAX_WAIT_MS - 1, true, 0))
        assertTrue(gate.canMount(10_000 + SceneStartup.MAX_WAIT_MS, true, 0))
        assertTrue(gate.canMount(30_000, true, 0))
    }
}
