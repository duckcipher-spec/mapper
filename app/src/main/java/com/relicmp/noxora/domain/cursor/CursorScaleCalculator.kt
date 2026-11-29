package com.relicmp.noxora.domain.cursor

object CursorScaleCalculator {

    fun pixelsPerCount(displayDpi: Int, mouseCpi: Int, cursorSpeed: Float = 1.0f): Float {
        val dpi = displayDpi.coerceIn(120, 800).toFloat()
        val cpi = mouseCpi.coerceIn(200, 16000).toFloat()
        val speed = cursorSpeed.coerceIn(0.1f, 5.0f)
        return (dpi / cpi) * speed
    }

    fun deltaCountsToPixels(
        deltaCounts: Int,
        displayDpi: Int,
        mouseCpi: Int,
        cursorSpeed: Float = 1.0f
    ): Float {
        return deltaCounts * pixelsPerCount(displayDpi, mouseCpi, cursorSpeed)
    }

    fun physicalInchTravelPx(displayDpi: Int, mouseCpi: Int, cursorSpeed: Float = 1.0f): Float {
        val cpi = mouseCpi.coerceIn(200, 16000)
        return deltaCountsToPixels(cpi, displayDpi, cpi, cursorSpeed)
    }
}
