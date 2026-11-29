package com.relicmp.noxora.ui.components

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import android.view.animation.DecelerateInterpolator
import androidx.core.content.ContextCompat
import com.relicmp.noxora.R

open class RingProgressButton @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private var progress: Float = 0f
    private var strokeWidthPx: Float = dpToPx(6f)
    private var holdMode: Boolean = false
    private var holdCompleted: Boolean = false
    private var holdAnimator: ValueAnimator? = null
    private val arcRect = RectF()

    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        color = ContextCompat.getColor(context, R.color.ring_track)
    }

    private val arcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }

    private val centerFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.text_on_accent)
        textAlign = Paint.Align.CENTER
        textSize = spToPx(13f)
        isFakeBoldText = true
    }

    var centerLabel: String = ""
        set(value) {
            field = value
            invalidate()
        }

    var onHoldStateChanged: ((Boolean) -> Unit)? = null
    var onHoldCompleted: (() -> Unit)? = null

    init {
        if (attrs != null) {
            val ta = context.obtainStyledAttributes(attrs, R.styleable.RingProgressButton)
            progress = ta.getFloat(R.styleable.RingProgressButton_ringProgress, 0f).coerceIn(0f, 1f)
            strokeWidthPx = ta.getDimension(R.styleable.RingProgressButton_ringStrokeWidth, dpToPx(6f))
            holdMode = ta.getBoolean(R.styleable.RingProgressButton_ringHoldMode, false)
            ta.recycle()
        }
        trackPaint.strokeWidth = strokeWidthPx
        arcPaint.strokeWidth = strokeWidthPx
        isClickable = holdMode
    }

    fun setProgress(value: Float) {
        progress = value.coerceIn(0f, 1f)
        invalidate()
    }

    fun resetHold() {
        holdAnimator?.cancel()
        holdCompleted = false
        progress = 0f
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val inset = strokeWidthPx * 0.75f
        arcRect.set(inset, inset, w - inset, h - inset)
        val start = ContextCompat.getColor(context, R.color.accent_orange_start)
        val end = ContextCompat.getColor(context, R.color.accent_orange_end)
        val grad = LinearGradient(0f, 0f, w.toFloat(), h.toFloat(), start, end, Shader.TileMode.CLAMP)
        arcPaint.shader = grad
        centerFillPaint.shader = grad
    }

    override fun onDraw(canvas: Canvas) {
        val cx = width * 0.5f
        val cy = height * 0.5f
        val outerRadius = minOf(cx, cy) - strokeWidthPx * 0.75f
        canvas.drawCircle(cx, cy, outerRadius, trackPaint)
        if (progress > 0.001f) {
            canvas.drawArc(arcRect, -90f, 360f * progress, false, arcPaint)
        }
        if (holdMode) {
            val innerRadius = (outerRadius - strokeWidthPx * 1.45f).coerceAtLeast(8f)
            canvas.drawCircle(cx, cy, innerRadius, centerFillPaint)
            if (centerLabel.isNotEmpty()) {
                val yOffset = (labelPaint.descent() + labelPaint.ascent()) * 0.5f
                canvas.drawText(centerLabel, cx, cy - yOffset, labelPaint)
            }
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!holdMode) return super.onTouchEvent(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                holdCompleted = false
                onHoldStateChanged?.invoke(true)
                MotionSpring.scaleTo(this, 0.95f)
                holdAnimator?.cancel()
                holdAnimator = ValueAnimator.ofFloat(progress, 1f).apply {
                    duration = 1200L
                    addUpdateListener { anim ->
                        progress = anim.animatedValue as Float
                        invalidate()
                        if (progress >= 0.999f && !holdCompleted) {
                            holdCompleted = true
                            MotionSpring.scaleTo(this@RingProgressButton, 1f)
                            onHoldCompleted?.invoke()
                        }
                    }
                    start()
                }
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                MotionSpring.scaleTo(this, 1f)
                if (!holdCompleted) {
                    onHoldStateChanged?.invoke(false)
                    holdAnimator?.cancel()
                    holdAnimator = ValueAnimator.ofFloat(progress, 0f).apply {
                        duration = 260L
                        interpolator = DecelerateInterpolator()
                        addUpdateListener {
                            progress = it.animatedValue as Float
                            invalidate()
                        }
                        start()
                    }
                }
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun onDetachedFromWindow() {
        holdAnimator?.cancel()
        super.onDetachedFromWindow()
    }

    private fun dpToPx(dp: Float): Float = dp * resources.displayMetrics.density
    private fun spToPx(sp: Float): Float = sp * resources.displayMetrics.density
}
