package com.relicmp.noxora.domain.display

import android.content.Context
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.Looper
import android.util.DisplayMetrics
import android.view.Display
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.min
import kotlin.math.roundToInt

data class DisplayGeometry(
    val widthPx: Int = 2400,
    val heightPx: Int = 1080,
    val densityDpi: Int = 420,
    val rotation: Int = 0
) {
    val safeWidthPx: Int
        get() = widthPx.coerceAtLeast(320)

    val safeHeightPx: Int
        get() = heightPx.coerceAtLeast(240)

    val safeDensityDpi: Int
        get() = densityDpi.coerceIn(120, 800)

    val smallestWidthDp: Float
        get() = min(safeWidthPx, safeHeightPx).toFloat() * 160f / safeDensityDpi.toFloat()

    fun normalizedToAbsX(xNorm: Float): Int {
        return (xNorm.coerceIn(0f, 1f) * safeWidthPx.toFloat()).roundToInt().coerceIn(0, safeWidthPx - 1)
    }

    fun normalizedToAbsY(yNorm: Float): Int {
        return (yNorm.coerceIn(0f, 1f) * safeHeightPx.toFloat()).roundToInt().coerceIn(0, safeHeightPx - 1)
    }

    fun absToNormalizedX(xPx: Float): Float {
        return (xPx / safeWidthPx.toFloat()).coerceIn(0f, 1f)
    }

    fun absToNormalizedY(yPx: Float): Float {
        return (yPx / safeHeightPx.toFloat()).coerceIn(0f, 1f)
    }
}

class DisplayGeometryTracker(context: Context) {

    private val appContext = context.applicationContext
    private val displayManager = appContext.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager
    private val handler = Handler(Looper.getMainLooper())
    private val _geometry = MutableStateFlow(readCurrentGeometry())
    val geometry: StateFlow<DisplayGeometry> = _geometry.asStateFlow()

    private var listening = false

    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) {
            if (displayId == Display.DEFAULT_DISPLAY) refresh()
        }

        override fun onDisplayRemoved(displayId: Int) {}

        override fun onDisplayChanged(displayId: Int) {
            if (displayId == Display.DEFAULT_DISPLAY) refresh()
        }
    }

    fun start() {
        if (listening) return
        listening = true
        refresh()
        displayManager?.registerDisplayListener(displayListener, handler)
    }

    fun stop() {
        if (!listening) return
        listening = false
        displayManager?.unregisterDisplayListener(displayListener)
    }

    fun refresh(): DisplayGeometry {
        val current = readCurrentGeometry()
        if (_geometry.value != current) {
            _geometry.value = current
        }
        return current
    }

    fun overrideForSync(widthPx: Int, heightPx: Int, densityDpi: Int) {
        val updated = DisplayGeometry(
            widthPx = widthPx.coerceAtLeast(320),
            heightPx = heightPx.coerceAtLeast(240),
            densityDpi = densityDpi.coerceIn(120, 800),
            rotation = _geometry.value.rotation
        )
        _geometry.value = updated
    }

    private fun readCurrentGeometry(): DisplayGeometry {
        val dm = appContext.resources.displayMetrics
        val defaultDisplay = displayManager?.getDisplay(Display.DEFAULT_DISPLAY)
        val rotation = defaultDisplay?.rotation ?: 0
        val outMetrics = DisplayMetrics()
        if (defaultDisplay != null) {
            @Suppress("DEPRECATION")
            defaultDisplay.getRealMetrics(outMetrics)
        }
        val w = if (outMetrics.widthPixels >= 320) outMetrics.widthPixels else dm.widthPixels.coerceAtLeast(320)
        val h = if (outMetrics.heightPixels >= 240) outMetrics.heightPixels else dm.heightPixels.coerceAtLeast(240)
        val dpi = if (outMetrics.densityDpi in 120..800) outMetrics.densityDpi else dm.densityDpi.coerceIn(120, 800)
        return DisplayGeometry(widthPx = w, heightPx = h, densityDpi = dpi, rotation = rotation)
    }
}
