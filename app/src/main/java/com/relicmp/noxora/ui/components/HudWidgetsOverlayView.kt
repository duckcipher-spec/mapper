package com.relicmp.noxora.ui.components

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import com.relicmp.noxora.data.model.RadialActionData
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

class HudWidgetsOverlayView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xAA10131A.toInt()
        style = Paint.Style.FILL
    }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x66FFFFFF
        style = Paint.Style.STROKE
        strokeWidth = 2f
    }
    private val accentPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xCCFF8A14.toInt()
        style = Paint.Style.FILL
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 12f * resources.displayMetrics.scaledDensity
    }
    private val pillRect = RectF()

    var showKeystrokes = false
    var showTelemetry = false
    var showTimer = false
    var activeKeystrokeText = ""
    var telemetryText = "0 Hz | 0.0 ms"
    var timerText = "01:00"
    var accentColor: Int = 0xFFFF8A14.toInt()
        set(value) {
            field = value
            accentPaint.color = (value and 0x00FFFFFF) or 0xCC000000.toInt()
            invalidate()
        }

    var radialVisible = false
    var radialItems: List<RadialActionData> = emptyList()
    var radialCenterX = 0f
    var radialCenterY = 0f
    var radialSelectedIndex = -1

    fun updateRadialSelection(cursorX: Float, cursorY: Float) {
        if (!radialVisible || radialItems.isEmpty()) return
        val dx = cursorX - radialCenterX
        val dy = cursorY - radialCenterY
        if (dx * dx + dy * dy < 400f) {
            radialSelectedIndex = -1
        } else {
            var angle = Math.toDegrees(atan2(dy.toDouble(), dx.toDouble()))
            if (angle < 0) angle += 360.0
            val step = 360.0 / radialItems.size
            radialSelectedIndex = ((angle / step).toInt()).coerceIn(0, radialItems.lastIndex)
        }
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val d = resources.displayMetrics.density
        var topOffset = 14f * d
        val leftPad = 14f * d

        if (showTelemetry) {
            val w = textPaint.measureText(telemetryText) + 22f * d
            val h = 26f * d
            pillRect.set(leftPad, topOffset, leftPad + w, topOffset + h)
            canvas.drawRoundRect(pillRect, 13f * d, 13f * d, bgPaint)
            canvas.drawRoundRect(pillRect, 13f * d, 13f * d, borderPaint)
            canvas.drawText(telemetryText, leftPad + 11f * d, topOffset + 17f * d, textPaint)
            topOffset += h + 6f * d
        }

        if (showTimer) {
            val label = "Timer $timerText"
            val w = textPaint.measureText(label) + 22f * d
            val h = 26f * d
            pillRect.set(leftPad, topOffset, leftPad + w, topOffset + h)
            canvas.drawRoundRect(pillRect, 13f * d, 13f * d, bgPaint)
            canvas.drawRoundRect(pillRect, 13f * d, 13f * d, borderPaint)
            canvas.drawText(label, leftPad + 11f * d, topOffset + 17f * d, textPaint)
            topOffset += h + 6f * d
        }

        if (showKeystrokes && activeKeystrokeText.isNotBlank()) {
            val w = textPaint.measureText(activeKeystrokeText) + 22f * d
            val h = 26f * d
            pillRect.set(leftPad, topOffset, leftPad + w, topOffset + h)
            canvas.drawRoundRect(pillRect, 13f * d, 13f * d, bgPaint)
            canvas.drawRoundRect(pillRect, 13f * d, 13f * d, borderPaint)
            canvas.drawText(activeKeystrokeText, leftPad + 11f * d, topOffset + 17f * d, textPaint)
        }

        if (radialVisible && radialItems.isNotEmpty()) {
            val radius = 105f * d
            canvas.drawCircle(radialCenterX, radialCenterY, radius, bgPaint)
            canvas.drawCircle(radialCenterX, radialCenterY, radius, borderPaint)
            val step = (2.0 * Math.PI) / radialItems.size
            for (i in radialItems.indices) {
                val angle = i * step + step * 0.5
                val ix = radialCenterX + (radius * 0.62f * cos(angle)).toFloat()
                val iy = radialCenterY + (radius * 0.62f * sin(angle)).toFloat()
                if (i == radialSelectedIndex) {
                    canvas.drawCircle(ix, iy, 28f * d, accentPaint)
                }
                val txt = radialItems[i].label
                val tw = textPaint.measureText(txt)
                canvas.drawText(txt, ix - tw * 0.5f, iy + 4f * d, textPaint)
            }
        }
    }
}

