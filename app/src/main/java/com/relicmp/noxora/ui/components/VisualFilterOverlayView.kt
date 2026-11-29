package com.relicmp.noxora.ui.components

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.provider.Settings
import android.util.AttributeSet
import android.view.Choreographer
import android.view.View
import com.relicmp.noxora.data.model.VisualFilterConfigData
import com.relicmp.noxora.domain.filter.EvaluatedVisualFilter
import com.relicmp.noxora.domain.filter.RainAdaptiveController
import com.relicmp.noxora.domain.filter.VisualFilterEffect
import com.relicmp.noxora.domain.filter.VisualFilterPresetRegistry
import kotlin.math.hypot
import kotlin.math.roundToInt

class VisualFilterOverlayView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private val gradientPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val vignettePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rainPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeWidth = 1.6f * resources.displayMetrics.density
    }

    private val rainController = RainAdaptiveController(maxDrops = MAX_RAIN_DROPS)
    private val rainX = FloatArray(MAX_RAIN_DROPS)
    private val rainY = FloatArray(MAX_RAIN_DROPS)
    private val rainSpeed = FloatArray(MAX_RAIN_DROPS)
    private val rainLen = FloatArray(MAX_RAIN_DROPS)
    private val rainAlpha = IntArray(MAX_RAIN_DROPS)
    private var rainInitialized = false

    private var currentConfig = VisualFilterConfigData()
    private var evaluated = VisualFilterPresetRegistry.evaluate(
        currentConfig.presetId,
        currentConfig.intensity,
        currentConfig.enabled
    )
    private var batterySaverEnabled = false
    private var lastFrameNs = 0L
    private var rainLoopRunning = false
    private var lastMeasuredFrameUs = 0L

    private val rainCallback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (!rainLoopRunning) return
            val elapsedNs = if (lastFrameNs == 0L) RainAdaptiveController.MIN_FRAME_INTERVAL_NS else frameTimeNanos - lastFrameNs
            if (elapsedNs >= RainAdaptiveController.MIN_FRAME_INTERVAL_NS) {
                val frameMs = (elapsedNs / 1_000_000f).coerceIn(1f, 120f)
                val nowMs = frameTimeNanos / 1_000_000L
                rainController.onFrameSample(frameMs, nowMs)
                lastFrameNs = frameTimeNanos
                val drawStartNs = System.nanoTime()
                if (rainController.shouldRenderRain(
                        rainEffectActive = evaluated.active && evaluated.effect == VisualFilterEffect.RAIN,
                        batterySaverEnabled = batterySaverEnabled,
                        animationsDisabled = areSystemAnimationsDisabled(),
                        nowMs = nowMs
                    )
                ) {
                    stepRain(elapsedNs / 1_000_000_000f)
                    invalidate()
                }
                lastMeasuredFrameUs = (System.nanoTime() - drawStartNs) / 1000L
            }
            if (rainLoopRunning) {
                Choreographer.getInstance().postFrameCallback(this)
            }
        }
    }

    init {
        setLayerType(LAYER_TYPE_HARDWARE, null)
        setWillNotDraw(false)
        isClickable = false
        isFocusable = false
    }

    fun applyConfig(config: VisualFilterConfigData, animateTransition: Boolean = true) {
        val presetChanged = (currentConfig.presetId != config.presetId) || (currentConfig.enabled != config.enabled)
        currentConfig = config
        evaluated = VisualFilterPresetRegistry.evaluate(config.presetId, config.intensity, config.enabled)
        rebuildCachedShaders(width, height)
        if (!evaluated.active) {
            stopRainLoop()
            animate().cancel()
            alpha = 0f
            visibility = GONE
            return
        }
        visibility = VISIBLE
        if (presetChanged && animateTransition && !areSystemAnimationsDisabled()) {
            animate().cancel()
            alpha = 0.15f
            animate().alpha(1f).setDuration(180L).start()
        } else {
            animate().cancel()
            alpha = 1f
        }
        syncRainLoopState()
        invalidate()
    }

    fun setBatterySaver(enabled: Boolean) {
        if (batterySaverEnabled == enabled) return
        batterySaverEnabled = enabled
        syncRainLoopState()
        invalidate()
    }

    fun stopAnimations() {
        stopRainLoop()
        animate().cancel()
    }

    fun lastRainStepUs(): Long = lastMeasuredFrameUs

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        rebuildCachedShaders(w, h)
        if (w > 0 && h > 0) {
            seedRainPool(w.toFloat(), h.toFloat())
        }
    }

    override fun onDetachedFromWindow() {
        stopAnimations()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        if (!evaluated.active || width <= 0 || height <= 0) return
        val w = width.toFloat()
        val h = height.toFloat()

        canvas.drawRect(0f, 0f, w, h, gradientPaint)
        if (evaluated.hasVignette) {
            canvas.drawRect(0f, 0f, w, h, vignettePaint)
        }
        if (evaluated.effect == VisualFilterEffect.RAIN &&
            rainInitialized &&
            rainController.shouldRenderRain(
                rainEffectActive = true,
                batterySaverEnabled = batterySaverEnabled,
                animationsDisabled = areSystemAnimationsDisabled(),
                nowMs = System.nanoTime() / 1_000_000L
            )
        ) {
            val drops = rainController.targetDropCount(evaluated.intensityFraction)
            val intensityScale = evaluated.intensityFraction
            for (i in 0 until drops) {
                val x = rainX[i]
                val y = rainY[i]
                val len = rainLen[i]
                val alphaByte = (rainAlpha[i] * intensityScale).roundToInt().coerceIn(12, 165)
                rainPaint.color = (alphaByte shl 24) or 0x00D7E8FF
                canvas.drawLine(x, y, x - len * 0.16f, y + len, rainPaint)
            }
        }
    }

    private fun rebuildCachedShaders(w: Int, h: Int) {
        if (w <= 0 || h <= 0 || !evaluated.active) {
            gradientPaint.shader = null
            vignettePaint.shader = null
            return
        }
        val wf = w.toFloat()
        val hf = h.toFloat()
        gradientPaint.shader = LinearGradient(
            0f,
            0f,
            0f,
            hf,
            evaluated.topArgb,
            evaluated.bottomArgb,
            Shader.TileMode.CLAMP
        )
        if (evaluated.hasVignette) {
            val radius = hypot(wf * 0.5f, hf * 0.5f).coerceAtLeast(1f)
            vignettePaint.shader = RadialGradient(
                wf * 0.5f,
                hf * 0.5f,
                radius,
                intArrayOf(Color.TRANSPARENT, Color.TRANSPARENT, evaluated.vignetteEdgeArgb),
                floatArrayOf(0f, 0.52f, 1f),
                Shader.TileMode.CLAMP
            )
        } else {
            vignettePaint.shader = null
        }
    }

    private fun seedRainPool(w: Float, h: Float) {
        val density = resources.displayMetrics.density
        var seed = 0x51A7F3C1
        for (i in 0 until MAX_RAIN_DROPS) {
            seed = seed * 1664525 + 1013904223
            val r1 = ((seed ushr 8) and 0xFFFF) / 65535f
            seed = seed * 1664525 + 1013904223
            val r2 = ((seed ushr 8) and 0xFFFF) / 65535f
            seed = seed * 1664525 + 1013904223
            val r3 = ((seed ushr 8) and 0xFFFF) / 65535f
            rainX[i] = r1 * w
            rainY[i] = r2 * h
            rainSpeed[i] = (460f + r3 * 420f) * density
            rainLen[i] = (14f + r3 * 16f) * density
            rainAlpha[i] = (65 + (r3 * 85f).roundToInt()).coerceIn(50, 160)
        }
        rainInitialized = true
    }

    private fun stepRain(dtSec: Float) {
        if (!rainInitialized || width <= 0 || height <= 0) return
        val dt = dtSec.coerceIn(0.008f, 0.08f)
        val w = width.toFloat()
        val h = height.toFloat()
        val count = rainController.targetDropCount(evaluated.intensityFraction)
        for (i in 0 until count) {
            val dy = rainSpeed[i] * dt
            val dx = -dy * 0.16f
            var nx = rainX[i] + dx
            var ny = rainY[i] + dy
            if (ny > h + rainLen[i]) {
                ny = -rainLen[i]
                nx = (nx + w * 0.37f) % w
            }
            if (nx < 0f) {
                nx += w
            }
            rainX[i] = nx
            rainY[i] = ny
        }
    }

    private fun syncRainLoopState() {
        val wantRain = evaluated.active &&
            evaluated.effect == VisualFilterEffect.RAIN &&
            !batterySaverEnabled &&
            !areSystemAnimationsDisabled()
        if (wantRain && !rainLoopRunning) {
            rainController.reset()
            lastFrameNs = 0L
            rainLoopRunning = true
            Choreographer.getInstance().postFrameCallback(rainCallback)
        } else if (!wantRain && rainLoopRunning) {
            stopRainLoop()
        }
    }

    private fun stopRainLoop() {
        rainLoopRunning = false
        Choreographer.getInstance().removeFrameCallback(rainCallback)
    }

    private fun areSystemAnimationsDisabled(): Boolean {
        val scale = runCatching {
            Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
        }.getOrDefault(1f)
        return scale <= 0f
    }

    companion object {
        private const val MAX_RAIN_DROPS = 72
    }
}
