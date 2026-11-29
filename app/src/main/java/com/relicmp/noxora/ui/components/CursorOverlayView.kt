package com.relicmp.noxora.ui.components

import android.content.Context
import android.graphics.Canvas
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.drawable.Drawable
import android.util.AttributeSet
import android.view.Choreographer
import android.view.View
import androidx.core.content.ContextCompat
import com.relicmp.noxora.R

class CursorOverlayView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr), Choreographer.FrameCallback {

    private val cursorResIds = intArrayOf(
        R.drawable.ic_cursor_1,
        R.drawable.ic_cursor_2,
        R.drawable.ic_cursor_3,
        R.drawable.ic_cursor_4,
        R.drawable.ic_cursor_5,
        R.drawable.ic_cursor_6
    )

    private val cursorReadBuf = FloatArray(4)
    private var activeDrawable: Drawable? = null
    private var targetX: Float = 0f
    private var targetY: Float = 0f
    private var targetVisible: Boolean = true
    private var drawnX: Float = -1f
    private var drawnY: Float = -1f
    private var cursorSizePx: Int = (28 * resources.displayMetrics.density).toInt()
    private var batterySaver: Boolean = false
    private var lastFrameNs: Long = 0L
    private var frameLoopActive: Boolean = false

    var onFrameMeasuredUs: ((Long) -> Unit)? = null
    var cursorStateProvider: ((FloatArray) -> Boolean)? = null

    init {
        setLayerType(LAYER_TYPE_HARDWARE, null)
        applyModel(0, 0xFFFF8A14.toInt(), 0.96f)
    }

    fun applyModel(modelId: Int, colorArgb: Int, opacity: Float) {
        val idx = modelId.coerceIn(0, cursorResIds.lastIndex)
        val drawable = ContextCompat.getDrawable(context, cursorResIds[idx])?.mutate()
        drawable?.colorFilter = PorterDuffColorFilter(colorArgb, PorterDuff.Mode.SRC_ATOP)
        drawable?.setBounds(0, 0, cursorSizePx, cursorSizePx)
        activeDrawable = drawable
        alpha = opacity.coerceIn(0.15f, 1f)
        invalidate()
    }

    fun setBatterySaver(enabled: Boolean) {
        batterySaver = enabled
    }

    fun updateCursorPosition(x: Float, y: Float, visible: Boolean) {
        targetX = x
        targetY = y
        targetVisible = visible
        val desiredVis = if (visible) VISIBLE else INVISIBLE
        if (visibility != desiredVis) {
            visibility = desiredVis
        }
    }

    fun startChoreographer() {
        if (frameLoopActive) return
        frameLoopActive = true
        lastFrameNs = 0L
        Choreographer.getInstance().postFrameCallback(this)
    }

    fun stopChoreographer() {
        frameLoopActive = false
        Choreographer.getInstance().removeFrameCallback(this)
    }

    override fun doFrame(frameTimeNanos: Long) {
        if (!frameLoopActive) return
        val minIntervalNs = if (batterySaver) 33_000_000L else 0L
        if (lastFrameNs == 0L || frameTimeNanos - lastFrameNs >= minIntervalNs) {
            if (lastFrameNs != 0L) {
                onFrameMeasuredUs?.invoke((frameTimeNanos - lastFrameNs) / 1000L)
            }
            lastFrameNs = frameTimeNanos
            val provider = cursorStateProvider
            if (provider != null && provider(cursorReadBuf)) {
                targetX = cursorReadBuf[0]
                targetY = cursorReadBuf[1]
                targetVisible = cursorReadBuf[2] > 0.5f
                val desiredVis = if (targetVisible) VISIBLE else INVISIBLE
                if (visibility != desiredVis) {
                    visibility = desiredVis
                }
            }
            if (drawnX != targetX || drawnY != targetY) {
                drawnX = targetX
                drawnY = targetY
                translationX = drawnX
                translationY = drawnY
            }
        }
        Choreographer.getInstance().postFrameCallback(this)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(cursorSizePx, cursorSizePx)
    }

    override fun onDraw(canvas: Canvas) {
        activeDrawable?.draw(canvas)
    }
}
