package com.relicmp.noxora.domain.filter

import com.relicmp.noxora.data.model.ViewConfigData
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

class OneEuroFilterKt(
    private var minCutoff: Float = 1.4f,
    private var beta: Float = 0.02f,
    private var dCutoff: Float = 1.0f
) {
    private var initialized = false
    private var lastRaw = 0f
    private var lastFiltered = 0f
    private var lastDerivFiltered = 0f

    fun configure(minCutoff: Float, beta: Float, dCutoff: Float = 1.0f) {
        this.minCutoff = max(0.05f, minCutoff)
        this.beta = max(0f, beta)
        this.dCutoff = max(0.1f, dCutoff)
    }

    fun filter(value: Float, dtSec: Float): Float {
        val dt = dtSec.coerceIn(0.0005f, 0.1f)
        if (!initialized) {
            initialized = true
            lastRaw = value
            lastFiltered = value
            lastDerivFiltered = 0f
            return value
        }
        val dValue = (value - lastRaw) / dt
        val alphaD = alpha(dCutoff, dt)
        lastDerivFiltered = alphaD * dValue + (1f - alphaD) * lastDerivFiltered
        val cutoff = minCutoff + beta * abs(lastDerivFiltered)
        val alphaX = alpha(cutoff, dt)
        lastFiltered = alphaX * value + (1f - alphaX) * lastFiltered
        lastRaw = value
        return lastFiltered
    }

    fun reset() {
        initialized = false
        lastRaw = 0f
        lastFiltered = 0f
        lastDerivFiltered = 0f
    }

    private fun alpha(cutoff: Float, dt: Float): Float {
        val tau = 1f / (2f * PI.toFloat() * max(0.01f, cutoff))
        return (1f / (1f + tau / dt)).coerceIn(0.001f, 1f)
    }
}

object ViewCurveCalculator {
    fun mapSensitivityCurve(sensitivity0To10: Float): Float {
        val s = sensitivity0To10.coerceIn(0f, 10f)
        return 0.08f + (0.14f * s) + (0.028f * s * s)
    }

    fun mapAccelerationGain(acceleration: Float, speedCountsPerSec: Float): Float {
        val clampedAccel = acceleration.coerceIn(0f, 2f)
        if (clampedAccel <= 0.0001f) return 1f
        val speedNorm = (speedCountsPerSec / 1800f).coerceIn(0f, 2.5f)
        return 1f + clampedAccel * speedNorm.toDouble().pow(1.35).toFloat()
    }
}

data class LeapfrogEvent(
    val slot: Int,
    val action: Int,
    val trackingId: Int,
    val x: Int,
    val y: Int
)

class LeapfrogViewSimulator(
    screenW: Int = 2400,
    screenH: Int = 1080,
    private var anchorXNorm: Float = 0.68f,
    private var anchorYNorm: Float = 0.50f,
    private var joystickExclusionX: Float = 0.36f
) {
    private var widthPx: Int = max(320, screenW)
    private var heightPx: Int = max(240, screenH)
    private val filterX = OneEuroFilterKt()
    private val filterY = OneEuroFilterKt()
    private var active: Boolean = false
    private var activeSlot = 1
    private var trackingId = 100
    private var curX = anchorXNorm * widthPx
    private var curY = anchorYNorm * heightPx
    private var prevVx = 0f
    private var prevVy = 0f
    private var config = ViewConfigData()

    var leapfrogCount: Int = 0
        private set

    fun minBoundX(): Float = max(joystickExclusionX * widthPx + 28f, widthPx * 0.06f)
    fun maxBoundX(): Float = widthPx * 0.94f
    fun minBoundY(): Float = heightPx * 0.08f
    fun maxBoundY(): Float = heightPx * 0.92f
    fun currentX(): Float = curX
    fun currentY(): Float = curY
    fun isActive(): Boolean = active

    fun configure(viewConfig: ViewConfigData, anchorX: Float = anchorXNorm, anchorY: Float = anchorYNorm) {
        config = viewConfig
        joystickExclusionX = viewConfig.joystickExclusionX.coerceIn(0.20f, 0.55f)
        anchorXNorm = anchorX.coerceIn(joystickExclusionX + 0.12f, 0.88f)
        anchorYNorm = anchorY.coerceIn(0.20f, 0.80f)
        filterX.configure(viewConfig.antiJitterMinCutoff, viewConfig.antiJitterBeta)
        filterY.configure(viewConfig.antiJitterMinCutoff, viewConfig.antiJitterBeta)
        if (!active) {
            curX = anchorXNorm * widthPx
            curY = anchorYNorm * heightPx
        }
    }

    fun updateDisplayGeometry(newWidthPx: Int, newHeightPx: Int) {
        widthPx = max(320, newWidthPx)
        heightPx = max(240, newHeightPx)
        active = false
        curX = anchorXNorm * widthPx
        curY = anchorYNorm * heightPx
        prevVx = 0f
        prevVy = 0f
        filterX.reset()
        filterY.reset()
    }

    fun setActive(enable: Boolean): List<LeapfrogEvent> {
        if (enable == active) return emptyList()
        if (enable) {
            active = true
            activeSlot = 1
            curX = anchorXNorm * widthPx
            curY = anchorYNorm * heightPx
            prevVx = 0f
            prevVy = 0f
            filterX.reset()
            filterY.reset()
            trackingId++
            return listOf(LeapfrogEvent(activeSlot, 1, trackingId, curX.roundToInt(), curY.roundToInt()))
        } else {
            active = false
            val up = LeapfrogEvent(activeSlot, 3, -1, curX.roundToInt(), curY.roundToInt())
            curX = anchorXNorm * widthPx
            curY = anchorYNorm * heightPx
            prevVx = 0f
            prevVy = 0f
            filterX.reset()
            filterY.reset()
            return listOf(up)
        }
    }

    fun step(
        rawDx: Float,
        rawDy: Float,
        dtSec: Float,
        sensX: Float = config.sensitivityX,
        sensY: Float = config.sensitivityY,
        accel: Float = config.acceleration
    ): List<LeapfrogEvent> {
        val events = mutableListOf<LeapfrogEvent>()
        if (!active) {
            events.addAll(setActive(true))
        }
        val dt = dtSec.coerceIn(0.0005f, 0.05f)
        val speed = hypot(rawDx.toDouble(), rawDy.toDouble()).toFloat() / dt
        val gain = ViewCurveCalculator.mapAccelerationGain(accel, speed)
        var dx = rawDx * ViewCurveCalculator.mapSensitivityCurve(sensX) * gain
        var dy = rawDy * ViewCurveCalculator.mapSensitivityCurve(sensY) * gain

        if (config.aimPcEnabled) {
            val mag = hypot(dx.toDouble(), dy.toDouble()).toFloat()
            if (mag < 6f && mag > 0.05f) {
                val precision = 0.72f + 0.28f * (mag / 6f)
                dx *= precision
                dy *= precision
            }
        }
        if (config.aimAssistStrength > 0.01f) {
            if (abs(dy) < 4.5f && abs(dx) > 0.4f) {
                dy *= 1f - (config.aimAssistStrength * 0.34f)
            }
        }

        dx = filterX.filter(dx, dt)
        dy = filterY.filter(dy, dt)

        if (config.antiStutterEnabled) {
            dx = dx * 0.82f + prevVx * 0.18f
            dy = dy * 0.82f + prevVy * 0.18f
            val maxStep = min(widthPx, heightPx).toFloat() * 0.22f
            val mag = hypot(dx.toDouble(), dy.toDouble()).toFloat()
            if (mag > maxStep && mag > 0.001f) {
                val ratio = maxStep / mag
                dx *= ratio
                dy *= ratio
            }
            prevVx = dx
            prevVy = dy
        }

        val nextX = curX + dx
        val nextY = curY + dy
        val minX = minBoundX()
        val maxX = maxBoundX()
        val minY = minBoundY()
        val maxY = maxBoundY()

        if (nextX <= minX || nextX >= maxX || nextY <= minY || nextY >= maxY) {
            val oldSlot = activeSlot
            val newSlot = if (oldSlot == 1) 2 else 1
            val ax = anchorXNorm * widthPx
            val ay = anchorYNorm * heightPx
            trackingId++
            val newTid = trackingId
            events.add(LeapfrogEvent(newSlot, 1, newTid, ax.roundToInt(), ay.roundToInt()))
            events.add(LeapfrogEvent(oldSlot, 3, -1, curX.roundToInt(), curY.roundToInt()))
            activeSlot = newSlot
            curX = (ax + dx).coerceIn(minX + 1f, maxX - 1f)
            curY = (ay + dy).coerceIn(minY + 1f, maxY - 1f)
            leapfrogCount++
            events.add(LeapfrogEvent(newSlot, 2, newTid, curX.roundToInt(), curY.roundToInt()))
            return events
        }
        curX = nextX.coerceIn(minX + 1f, maxX - 1f)
        curY = nextY.coerceIn(minY + 1f, maxY - 1f)
        events.add(LeapfrogEvent(activeSlot, 2, trackingId, curX.roundToInt(), curY.roundToInt()))
        return events
    }
}
