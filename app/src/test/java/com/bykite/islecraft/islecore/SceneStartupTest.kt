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
        assertFalse(gate.canMount(66_000,true, 0))
        assertFalse(gate.canMount(67_000,false, 350 * mb))
        assertTrue(gate.canMount(67_250,false, 350 * mb))
        assertTrue(SceneStartup(6144 * mb, 58_000).canPrewarm(false, free))
        assertTrue(SceneStartup(3072 * mb, 99_000).canMount(99_001,false, free))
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
