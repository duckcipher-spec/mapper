package com.relicmp.noxora

import com.relicmp.noxora.data.model.ViewConfigData
import com.relicmp.noxora.domain.display.DisplayGeometry
import com.relicmp.noxora.domain.filter.LeapfrogViewSimulator
import com.relicmp.noxora.domain.filter.OneEuroFilterKt
import com.relicmp.noxora.domain.filter.ViewCurveCalculator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

class ViewSimulationStage6ATest {

    @Test
    fun sensitivityZeroToTenAndAccelerationCurvesAreMonotonicAndBounded() {
        val g0 = ViewCurveCalculator.mapSensitivityCurve(0f)
        val g5 = ViewCurveCalculator.mapSensitivityCurve(5f)
        val g10 = ViewCurveCalculator.mapSensitivityCurve(10f)
        assertEquals(0.08f, g0, 0.001f)
        assertEquals(1.48f, g5, 0.001f)
        assertEquals(4.28f, g10, 0.001f)
        assertTrue(g0 < g5 && g5 < g10)
        assertEquals(g0, ViewCurveCalculator.mapSensitivityCurve(-5f), 0.0001f)
        assertEquals(g10, ViewCurveCalculator.mapSensitivityCurve(25f), 0.0001f)

        assertEquals(1.0f, ViewCurveCalculator.mapAccelerationGain(0f, 4000f), 0.0001f)
        val aSlow = ViewCurveCalculator.mapAccelerationGain(0.8f, 600f)
        val aFast = ViewCurveCalculator.mapAccelerationGain(0.8f, 3200f)
        assertTrue(aSlow > 1.0f)
        assertTrue(aFast > aSlow)
    }

    @Test
    fun oneEuroFilterReducesMicroJitterVarianceSignificantly() {
        val filter = OneEuroFilterKt(minCutoff = 1.1f, beta = 0.015f)
        val rawSamples = mutableListOf<Float>()
        val filteredSamples = mutableListOf<Float>()
        for (i in 0 until 80) {
            val raw = if (i % 2 == 0) 1.5f else -1.5f
            val out = filter.filter(raw, 0.008f)
            if (i >= 15) {
                rawSamples.add(raw)
                filteredSamples.add(out)
            }
        }
        val rawVar = rawSamples.map { it * it }.average()
        val filtVar = filteredSamples.map { it * it }.average()
        assertTrue(filtVar < rawVar * 0.30)
    }

    @Test
    fun infinityLeapfrogSimulationHarnessHasZeroTouchGapsZeroOobAndProtectsJoystickZone() {
        val sim = LeapfrogViewSimulator(screenW = 2400, screenH = 1080)
        val cfg = ViewConfigData(
            sensitivityX = 6.5f,
            sensitivityY = 5.5f,
            acceleration = 0.45f,
            antiJitterMinCutoff = 1.2f,
            antiJitterBeta = 0.02f,
            aimAssistStrength = 0.4f,
            aimPcEnabled = true,
            antiStutterEnabled = true,
            joystickExclusionX = 0.36f
        )
        sim.configure(cfg, anchorX = 0.68f, anchorY = 0.50f)

        val initEvents = sim.setActive(true)
        assertEquals(1, initEvents.size)
        var activeTouches = 1
        var zeroTouchFrames = 0
        var outOfBounds = 0
        var joystickViolations = 0
        var lastTid = initEvents[0].trackingId
        var prevX = initEvents[0].x.toFloat()
        var prevY = initEvents[0].y.toFloat()
        var maxJump = 0f
        val joyLimitPx = cfg.joystickExclusionX * 2400f

        fun verifyEvents(events: List<com.relicmp.noxora.domain.filter.LeapfrogEvent>) {
            var reanchored = false
            for (ev in events) {
                when (ev.action) {
                    1 -> {
                        activeTouches++
                        assertTrue(ev.trackingId > lastTid)
                        lastTid = ev.trackingId
                        reanchored = true
                    }
                    3 -> {
                        activeTouches--
                        assertEquals(-1, ev.trackingId)
                        assertTrue(activeTouches >= 1)
                    }
                    2 -> {
                        assertEquals(lastTid, ev.trackingId)
                        if (ev.x < 0 || ev.x >= 2400 || ev.y < 0 || ev.y >= 1080) outOfBounds++
                        if (ev.x <= joyLimitPx) joystickViolations++
                        if (!reanchored) {
                            val d = hypot((ev.x - prevX).toDouble(), (ev.y - prevY).toDouble()).toFloat()
                            if (d > maxJump) maxJump = d
                        }
                        prevX = ev.x.toFloat()
                        prevY = ev.y.toFloat()
                    }
                }
            }
            if (activeTouches <= 0) zeroTouchFrames++
        }

        val dirs = listOf(
            28f to 0f, -28f to 0f, 0f to 24f, 0f to -24f,
            22f to 18f, -22f to 18f, 22f to -18f, -22f to -18f
        )
        for ((dx, dy) in dirs) {
            repeat(120) {
                verifyEvents(sim.step(dx, dy, 0.008f))
            }
        }
        repeat(240) { i ->
            val a = i * 0.12
            verifyEvents(sim.step((cos(a) * 20.0).toFloat(), (sin(a) * 20.0).toFloat(), 0.008f))
        }
        repeat(100) { i ->
            val micro = if (i % 2 == 0) 1.2f else -1.2f
            verifyEvents(sim.step(micro, -micro * 0.5f, 0.008f))
        }

        assertEquals(0, zeroTouchFrames)
        assertEquals(0, outOfBounds)
        assertEquals(0, joystickViolations)
        assertTrue(sim.leapfrogCount >= 4)
        assertTrue(maxJump < 260f)

        val unhit = sim.setActive(false)
        assertEquals(1, unhit.size)
        assertEquals(3, unhit[0].action)
        assertFalse(sim.isActive())
        assertTrue(abs(sim.currentX() - (0.68f * 2400f)) <= 2f)
        assertTrue(abs(sim.currentY() - (0.50f * 1080f)) <= 2f)
    }

    @Test
    fun dynamicDisplayGeometryRescalesNormalizedCoordinatesProportionally() {
        val gFull = DisplayGeometry(widthPx = 2400, heightPx = 1080, densityDpi = 420)
        val gScaled = DisplayGeometry(widthPx = 1600, heightPx = 720, densityDpi = 320)

        assertEquals(1800, gFull.normalizedToAbsX(0.75f))
        assertEquals(540, gFull.normalizedToAbsY(0.50f))
        assertEquals(1200, gScaled.normalizedToAbsX(0.75f))
        assertEquals(360, gScaled.normalizedToAbsY(0.50f))
        assertEquals((720f * 160f / 320f).roundToInt(), gScaled.smallestWidthDp.roundToInt())

        val sim = LeapfrogViewSimulator(gFull.safeWidthPx, gFull.safeHeightPx)
        sim.updateDisplayGeometry(gScaled.safeWidthPx, gScaled.safeHeightPx)
        assertTrue(abs(sim.currentX() - (0.68f * 1600f)) <= 2f)
        assertTrue(abs(sim.currentY() - (0.50f * 720f)) <= 2f)
    }
}
