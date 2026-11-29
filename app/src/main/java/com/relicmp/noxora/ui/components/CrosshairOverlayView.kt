package com.relicmp.noxora.ui.components

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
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
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private var config = CrosshairConfigData()
    private var inViewMode = false

    fun applyConfig(cfg: CrosshairConfigData, viewModeActive: Boolean) {
        config = cfg
        inViewMode = viewModeActive
        val shouldShow = cfg.enabled && (!cfg.showOnlyInViewMode || viewModeActive)
        visibility = if (shouldShow) VISIBLE else GONE
        strokePaint.color = cfg.colorArgb
        strokePaint.strokeWidth = (cfg.thicknessDp * resources.displayMetrics.density).coerceAtLeast(1.5f)
        fillPaint.color = cfg.colorArgb
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        if (!config.enabled) return
        val cx = width * 0.5f
        val cy = height * 0.5f
        val radius = config.sizeDp * 0.5f * resources.displayMetrics.density
        val gap = (radius * 0.28f).coerceAtLeast(3f)
        when (config.shape) {
            "DOT" -> canvas.drawCircle(cx, cy, (strokePaint.strokeWidth * 1.4f).coerceAtLeast(3f), fillPaint)
            "CIRCLE" -> canvas.drawCircle(cx, cy, radius * 0.75f, strokePaint)
            "CROSS" -> {
                canvas.drawLine(cx - radius, cy, cx - gap, cy, strokePaint)
                canvas.drawLine(cx + gap, cy, cx + radius, cy, strokePaint)
                canvas.drawLine(cx, cy - radius, cx, cy - gap, strokePaint)
                canvas.drawLine(cx, cy + gap, cx, cy + radius, strokePaint)
            }
            else -> {
                canvas.drawCircle(cx, cy, (strokePaint.strokeWidth * 1.1f).coerceAtLeast(2.5f), fillPaint)
                canvas.drawLine(cx - radius, cy, cx - gap, cy, strokePaint)
                canvas.drawLine(cx + gap, cy, cx + radius, cy, strokePaint)
                canvas.drawLine(cx, cy - radius, cx, cy - gap, strokePaint)
                canvas.drawLine(cx, cy + gap, cx, cy + radius, strokePaint)
            }
        }
    }
}

