package com.relicmp.noxora

import com.relicmp.noxora.domain.filter.LeapfrogViewSimulator
import com.relicmp.noxora.domain.filter.OneEuroFilterKt
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class OneEuroAndLeapfrogTest {

    @Test
    fun oneEuroFilterAttenuatesMicroJitter() {
        val filter = OneEuroFilterKt(minCutoff = 1.2f, beta = 0.02f)
        var rawEnergy = 0f
        var filteredEnergy = 0f
        for (i in 0 until 60) {
            val jitter = if (i % 2 == 0) 1.0f else -1.0f
            val out = filter.filter(jitter, 0.008f)
            if (i >= 10) {
                rawEnergy += abs(jitter)
                filteredEnergy += abs(out)
            }
        }
        assertTrue(filteredEnergy < rawEnergy * 0.65f)
    }

    @Test
    fun infinityLeapfrogReanchorsWithZeroGapAndRespectsJoystickExclusion() {
        val sim = LeapfrogViewSimulator(screenW = 2400, screenH = 1080, joystickExclusionX = 0.36f)
        var sawDownBeforeUpSwap = false
        for (step in 0 until 150) {
            val events = sim.step(rawDx = -40f, rawDy = 0f, dtSec = 0.008f, sensX = 7.5f, sensY = 6.0f, accel = 0.2f)
            if (events.size == 3 &&
                events[0].action == 1 &&
                events[1].action == 3 &&
                events[0].slot != events[1].slot
            ) {
                sawDownBeforeUpSwap = true
            }
            for (ev in events) {
                if (ev.action == 1) {
                    assertTrue(ev.x > (2400 * 0.36f).toInt())
                }
            }
        }
        assertTrue(sawDownBeforeUpSwap)
        assertTrue(sim.leapfrogCount > 0)
    }
}
