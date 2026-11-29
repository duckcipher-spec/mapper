package com.relicmp.noxora.ui.components

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.provider.Settings
import android.util.AttributeSet
import android.view.View
import android.view.animation.LinearInterpolator
import androidx.core.content.ContextCompat
import com.relicmp.noxora.R
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

open class AmbientBackdropView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val blobPaint1 = Paint(Paint.ANTI_ALIAS_FLAG)
    private val blobPaint2 = Paint(Paint.ANTI_ALIAS_FLAG)
    private val blobPaint3 = Paint(Paint.ANTI_ALIAS_FLAG)

    private var phase = 0f
    private var batterySaver = false
    private var animator: ValueAnimator? = null

    private val bgStart = ContextCompat.getColor(context, R.color.bg_gradient_start)
    private val bgEnd = ContextCompat.getColor(context, R.color.bg_gradient_end)
    private val blobLavender = ContextCompat.getColor(context, R.color.bg_blob_lavender)
    private val blobCool = ContextCompat.getColor(context, R.color.bg_blob_cool)
    private val blobWarm = ContextCompat.getColor(context, R.color.bg_blob_warm)

    fun setBatterySaverEnabled(enabled: Boolean) {
        batterySaver = enabled
        if (enabled) {
            stopDrift()
        } else if (isAttachedToWindow) {
            startDriftIfAllowed()
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        startDriftIfAllowed()
    }

    override fun onDetachedFromWindow() {
        stopDrift()
        super.onDetachedFromWindow()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w <= 0 || h <= 0) return
        bgPaint.shader = LinearGradient(
            0f, 0f, w.toFloat(), h.toFloat(),
            bgStart, bgEnd, Shader.TileMode.CLAMP
        )
        val r1 = maxOf(w, h) * 0.42f
        val r2 = maxOf(w, h) * 0.36f
        val r3 = maxOf(w, h) * 0.28f
        blobPaint1.shader = RadialGradient(0f, 0f, r1, blobLavender, 0x00A9AEC8, Shader.TileMode.CLAMP)
        blobPaint2.shader = RadialGradient(0f, 0f, r2, blobCool, 0x00B4BCD6, Shader.TileMode.CLAMP)
        blobPaint3.shader = RadialGradient(0f, 0f, r3, blobWarm, 0x00FF9A1F, Shader.TileMode.CLAMP)
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        canvas.drawRect(0f, 0f, w, h, bgPaint)

        val rad = phase * 2f * PI.toFloat()
        val r1 = maxOf(w, h) * 0.42f
        val r2 = maxOf(w, h) * 0.36f
        val r3 = maxOf(w, h) * 0.28f

        canvas.save()
        canvas.translate(w * 0.24f + cos(rad) * w * 0.06f, h * 0.26f + sin(rad) * h * 0.08f)
        canvas.drawCircle(0f, 0f, r1, blobPaint1)
        canvas.restore()

        canvas.save()
        canvas.translate(w * 0.78f - sin(rad) * w * 0.05f, h * 0.72f + cos(rad) * h * 0.07f)
        canvas.drawCircle(0f, 0f, r2, blobPaint2)
        canvas.restore()

        canvas.save()
        canvas.translate(w * 0.62f + cos(rad * 0.7f) * w * 0.04f, h * 0.18f + sin(rad * 0.7f) * h * 0.05f)
        canvas.drawCircle(0f, 0f, r3, blobPaint3)
        canvas.restore()
    }

    private fun startDriftIfAllowed() {
        if (batterySaver || !areAnimationsEnabled()) return
        if (animator?.isRunning == true) return
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 22000L
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener {
                phase = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    private fun stopDrift() {
        animator?.cancel()
        animator = null
    }

    private fun areAnimationsEnabled(): Boolean {
        val scale = runCatching {
            Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
        }.getOrDefault(1f)
        return scale > 0f
    }
}
