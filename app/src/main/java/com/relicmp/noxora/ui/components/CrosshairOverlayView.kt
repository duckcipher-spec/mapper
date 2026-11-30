package com.relicmp.noxora.ui.components

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.util.AttributeSet
import android.view.View
import com.relicmp.noxora.data.model.CrosshairConfigData

class CrosshairOverlayView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val outlinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        color = 0xAA000000.toInt()
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val diamondPath = Path()
    private val hsvBuf = floatArrayOf(0f, 0.9f, 1f)
    private var config = CrosshairConfigData()
    private var inViewMode = false
    private var batterySaver = false
    private var fireExpandPx = 0f

    fun setBatterySaver(enabled: Boolean) {
        batterySaver = enabled
        invalidate()
    }

    fun triggerFireFeedback() {
        if (!config.fireFeedbackEnabled) return
        fireExpandPx = 6f * resources.displayMetrics.density
        invalidate()
    }

    fun applyConfig(cfg: CrosshairConfigData, viewModeActive: Boolean) {
        config = cfg
        inViewMode = viewModeActive
        val shouldShow = cfg.enabled && (!cfg.showOnlyInViewMode || viewModeActive)
        visibility = if (shouldShow) VISIBLE else GONE
        alpha = cfg.opacity.coerceIn(0.2f, 1f)
        val sw = (cfg.thicknessDp * resources.displayMetrics.density).coerceAtLeast(1.5f)
        strokePaint.color = cfg.colorArgb
        strokePaint.strokeWidth = sw
        outlinePaint.strokeWidth = sw + (1.5f * resources.displayMetrics.density)
        fillPaint.color = cfg.colorArgb
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        if (!config.enabled) return
        if (config.rgbPulseEnabled && !batterySaver) {
            val hue = ((System.currentTimeMillis() / 18L) % 360L).toFloat()
            hsvBuf[0] = hue
            val rgb = android.graphics.Color.HSVToColor(hsvBuf)
            strokePaint.color = rgb
            fillPaint.color = rgb
            postInvalidateDelayed(33L)
        }
        if (fireExpandPx > 0.2f) {
            fireExpandPx *= 0.72f
            postInvalidateDelayed(16L)
        } else {
            fireExpandPx = 0f
        }
        val d = resources.displayMetrics.density
        val cx = width * 0.5f + config.offsetXDp * d
        val cy = height * 0.5f + config.offsetYDp * d
        val radius = config.sizeDp * 0.5f * d + fireExpandPx
        val gap = (radius * 0.28f).coerceAtLeast(3f) + fireExpandPx * 0.5f
        val dotR = (strokePaint.strokeWidth * 1.15f).coerceAtLeast(2.5f)

        when (config.shape) {
            "DOT" -> {
                canvas.drawCircle(cx, cy, dotR + 1.5f, outlinePaint)
                canvas.drawCircle(cx, cy, dotR * 1.25f, fillPaint)
            }
            "CIRCLE" -> {
                canvas.drawCircle(cx, cy, radius * 0.72f, outlinePaint)
                canvas.drawCircle(cx, cy, radius * 0.72f, strokePaint)
                canvas.drawCircle(cx, cy, dotR * 0.85f, fillPaint)
            }
            "CROSS" -> {
                drawCrossLines(canvas, cx, cy, radius, gap, outlinePaint)
                drawCrossLines(canvas, cx, cy, radius, gap, strokePaint)
            }
            "PLUS_CIRCLE" -> {
                canvas.drawCircle(cx, cy, radius * 0.72f, outlinePaint)
                drawCrossLines(canvas, cx, cy, radius, gap, outlinePaint)
                canvas.drawCircle(cx, cy, radius * 0.72f, strokePaint)
                drawCrossLines(canvas, cx, cy, radius, gap, strokePaint)
                canvas.drawCircle(cx, cy, dotR * 0.85f, fillPaint)
            }
            "TACTICAL_SCOPE" -> {
                canvas.drawCircle(cx, cy, radius * 0.85f, outlinePaint)
                drawCrossLines(canvas, cx, cy, radius * 1.15f, radius * 0.45f, outlinePaint)
                canvas.drawCircle(cx, cy, radius * 0.85f, strokePaint)
                drawCrossLines(canvas, cx, cy, radius * 1.15f, radius * 0.45f, strokePaint)
                canvas.drawCircle(cx, cy, dotR, fillPaint)
            }
            "CHEVRON" -> {
                val arm = radius * 0.65f
                canvas.drawLine(cx - arm, cy + arm * 0.7f, cx, cy - arm * 0.35f, outlinePaint)
                canvas.drawLine(cx, cy - arm * 0.35f, cx + arm, cy + arm * 0.7f, outlinePaint)
                canvas.drawLine(cx - arm, cy + arm * 0.7f, cx, cy - arm * 0.35f, strokePaint)
                canvas.drawLine(cx, cy - arm * 0.35f, cx + arm, cy + arm * 0.7f, strokePaint)
                canvas.drawCircle(cx, cy - arm * 0.35f, dotR * 0.9f, fillPaint)
            }
            "X_MARK" -> {
                val r = radius * 0.72f
                val g = gap * 0.85f
                drawDiagLines(canvas, cx, cy, r, g, outlinePaint)
                drawDiagLines(canvas, cx, cy, r, g, strokePaint)
                canvas.drawCircle(cx, cy, dotR * 0.9f, fillPaint)
            }
            "DIAMOND" -> {
                val r = radius * 0.75f
                diamondPath.reset()
                diamondPath.moveTo(cx, cy - r)
                diamondPath.lineTo(cx + r, cy)
                diamondPath.lineTo(cx, cy + r)
                diamondPath.lineTo(cx - r, cy)
                diamondPath.close()
                canvas.drawPath(diamondPath, outlinePaint)
                canvas.drawPath(diamondPath, strokePaint)
                canvas.drawCircle(cx, cy, dotR * 0.9f, fillPaint)
            }
            else -> {
                drawCrossLines(canvas, cx, cy, radius, gap, outlinePaint)
                drawCrossLines(canvas, cx, cy, radius, gap, strokePaint)
                canvas.drawCircle(cx, cy, dotR, fillPaint)
            }
        }
    }

    private fun drawCrossLines(canvas: Canvas, cx: Float, cy: Float, radius: Float, gap: Float, paint: Paint) {
        canvas.drawLine(cx - radius, cy, cx - gap, cy, paint)
        canvas.drawLine(cx + gap, cy, cx + radius, cy, paint)
        canvas.drawLine(cx, cy - radius, cx, cy - gap, paint)
        canvas.drawLine(cx, cy + gap, cx, cy + radius, paint)
    }

    private fun drawDiagLines(canvas: Canvas, cx: Float, cy: Float, r: Float, g: Float, paint: Paint) {
        canvas.drawLine(cx - r, cy - r, cx - g, cy - g, paint)
        canvas.drawLine(cx + g, cy + g, cx + r, cy + r, paint)
        canvas.drawLine(cx + r, cy - r, cx + g, cy - g, paint)
        canvas.drawLine(cx - g, cy + g, cx - r, cy + r, paint)
    }

    companion object {
        val THEME_NAMES: List<Pair<String, String>> = listOf(
            "CROSS_DOT" to "Cross + Dot",
            "PLUS_CIRCLE" to "Plus + Bulat",
            "TACTICAL_SCOPE" to "Tactical Scope",
            "CHEVRON" to "Chevron Aim",
            "X_MARK" to "X-Mark",
            "DIAMOND" to "Diamond",
            "CIRCLE" to "Circle + Dot",
            "DOT" to "Dot Presisi"
        )
    }
}
