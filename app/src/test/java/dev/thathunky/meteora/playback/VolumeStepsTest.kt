package dev.thathunky.meteora.playback

import org.junit.Assert.assertEquals
import org.junit.Test

class VolumeStepsTest {
    private var now = 0L
    private val steps = VolumeSteps { now }

    @Test fun `quick presses add up while the PC still reports the old volume`() {
        assertEquals(listOf(55, 60, 65), List(3) { now += 100; steps.step(50, 5) })
        assertEquals(60, steps.step(50, -5))
    }

    @Test fun `after a pause the PC's own volume counts again`() {
        steps.step(50, 5)
        now += 5_000
        assertEquals(25, steps.step(20, 5))
    }

    @Test fun `stays within 0 and 100, and goes on from a set value`() {
        assertEquals(100, steps.step(98, 5))
        assertEquals(0, steps.set(-3))
        assertEquals(5, steps.step(98, 5))
    }
}
