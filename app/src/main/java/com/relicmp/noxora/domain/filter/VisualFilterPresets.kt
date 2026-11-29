package com.relicmp.noxora.domain.filter

import android.graphics.Color
import kotlin.math.roundToInt

enum class VisualFilterEffect {
    NONE,
    RAIN
}

data class VisualFilterPresetSpec(
    val id: String,
    val label: String,
    val description: String,
    val topRgb: Int,
    val bottomRgb: Int,
    val maxTopAlpha: Float,
    val maxBottomAlpha: Float,
    val vignetteRgb: Int,
    val maxVignetteAlpha: Float,
    val effect: VisualFilterEffect = VisualFilterEffect.NONE,
    val previewStartArgb: Int,
    val previewEndArgb: Int
)

data class EvaluatedVisualFilter(
    val active: Boolean,
    val presetId: String,
    val intensityFraction: Float,
    val topArgb: Int,
    val bottomArgb: Int,
    val vignetteEdgeArgb: Int,
    val hasVignette: Boolean,
    val effect: VisualFilterEffect
)

object VisualFilterPresetRegistry {
    const val ID_NONE = "none"
    const val ID_BRIGHT = "bright"
    const val ID_DARK = "dark"
    const val ID_SUNSET = "sunset"
    const val ID_RAIN = "rain"

    val presets: List<VisualFilterPresetSpec> = listOf(
        VisualFilterPresetSpec(
            id = ID_NONE,
            label = "Tanpa Filter",
            description = "Tampilan asli game tanpa lapisan visual tambahan.",
            topRgb = 0x000000,
            bottomRgb = 0x000000,
            maxTopAlpha = 0f,
            maxBottomAlpha = 0f,
            vignetteRgb = 0x000000,
            maxVignetteAlpha = 0f,
            effect = VisualFilterEffect.NONE,
            previewStartArgb = 0xFFE9ECF2.toInt(),
            previewEndArgb = 0xFFD9DEE8.toInt()
        ),
        VisualFilterPresetSpec(
            id = ID_BRIGHT,
            label = "Terang",
            description = "Lapisan cahaya putih hangat lembut di atas layar.",
            topRgb = 0xFFF9E8,
            bottomRgb = 0xFFF2D4,
            maxTopAlpha = 0.24f,
            maxBottomAlpha = 0.16f,
            vignetteRgb = 0xFFF9E8,
            maxVignetteAlpha = 0f,
            effect = VisualFilterEffect.NONE,
            previewStartArgb = 0xFFFFF6DC.toInt(),
            previewEndArgb = 0xFFFFE7B3.toInt()
        ),
        VisualFilterPresetSpec(
            id = ID_DARK,
            label = "Gelap",
            description = "Peredupan nyaman dengan vignette lembut di tepi layar.",
            topRgb = 0x0B101A,
            bottomRgb = 0x05070D,
            maxTopAlpha = 0.36f,
            maxBottomAlpha = 0.44f,
            vignetteRgb = 0x000000,
            maxVignetteAlpha = 0.48f,
            effect = VisualFilterEffect.NONE,
            previewStartArgb = 0xFF2B3447.toInt(),
            previewEndArgb = 0xFF10141F.toInt()
        ),
        VisualFilterPresetSpec(
            id = ID_SUNSET,
            label = "Sore",
            description = "Gradien amber ke jingga dari atas dengan vignette tipis.",
            topRgb = 0xFF9E2C,
            bottomRgb = 0xFF5E1A,
            maxTopAlpha = 0.34f,
            maxBottomAlpha = 0.18f,
            vignetteRgb = 0x1F0C04,
            maxVignetteAlpha = 0.28f,
            effect = VisualFilterEffect.NONE,
            previewStartArgb = 0xFFFFAE42.toInt(),
            previewEndArgb = 0xFFFF6A24.toInt()
        ),
        VisualFilterPresetSpec(
            id = ID_RAIN,
            label = "Hujan",
            description = "Tint biru keabuan dingin dengan efek garis hujan adaptif.",
            topRgb = 0x2B4666,
            bottomRgb = 0x1B2D44,
            maxTopAlpha = 0.30f,
            maxBottomAlpha = 0.24f,
            vignetteRgb = 0x0D1929,
            maxVignetteAlpha = 0.26f,
            effect = VisualFilterEffect.RAIN,
            previewStartArgb = 0xFF4F7299.toInt(),
            previewEndArgb = 0xFF233852.toInt()
        )
    )

    fun findById(id: String?): VisualFilterPresetSpec {
        return presets.firstOrNull { it.id == id } ?: presets[0]
    }

    fun isKnownPreset(id: String?): Boolean {
        return presets.any { it.id == id }
    }

    fun evaluate(presetId: String, intensity: Int, enabled: Boolean): EvaluatedVisualFilter {
        val spec = findById(presetId)
        val clamped = intensity.coerceIn(0, 100)
        val fraction = clamped / 100f
        if (!enabled || spec.id == ID_NONE || clamped == 0) {
            return EvaluatedVisualFilter(
                active = false,
                presetId = spec.id,
                intensityFraction = 0f,
                topArgb = Color.TRANSPARENT,
                bottomArgb = Color.TRANSPARENT,
                vignetteEdgeArgb = Color.TRANSPARENT,
                hasVignette = false,
                effect = VisualFilterEffect.NONE
            )
        }
        val topAlpha = (spec.maxTopAlpha * fraction * 255f).roundToInt().coerceIn(0, 255)
        val bottomAlpha = (spec.maxBottomAlpha * fraction * 255f).roundToInt().coerceIn(0, 255)
        val vigAlpha = (spec.maxVignetteAlpha * fraction * 255f).roundToInt().coerceIn(0, 255)
        return EvaluatedVisualFilter(
            active = true,
            presetId = spec.id,
            intensityFraction = fraction,
            topArgb = (topAlpha shl 24) or (spec.topRgb and 0x00FFFFFF),
            bottomArgb = (bottomAlpha shl 24) or (spec.bottomRgb and 0x00FFFFFF),
            vignetteEdgeArgb = (vigAlpha shl 24) or (spec.vignetteRgb and 0x00FFFFFF),
            hasVignette = vigAlpha > 0,
            effect = spec.effect
        )
    }
}

class RainAdaptiveController(
    private val maxDrops: Int = 72,
    private val minDrops: Int = 12,
    private val slowFrameThresholdMs: Float = 24f,
    private val pauseFrameThresholdMs: Float = 40f,
    private val slowFramesToPause: Int = 4,
    private val pauseCooldownMs: Long = 2500L
) {
    private var scaleFactor: Float = 1.0f
    private var consecutiveSlowFrames: Int = 0
    private var pausedUntilMs: Long = 0L

    fun isPaused(nowMs: Long): Boolean = nowMs < pausedUntilMs

    fun shouldRenderRain(
        rainEffectActive: Boolean,
        batterySaverEnabled: Boolean,
        animationsDisabled: Boolean,
        nowMs: Long
    ): Boolean {
        if (!rainEffectActive || batterySaverEnabled || animationsDisabled) {
            return false
        }
        return !isPaused(nowMs)
    }

    fun onFrameSample(frameTimeMs: Float, nowMs: Long) {
        if (frameTimeMs >= pauseFrameThresholdMs) {
            consecutiveSlowFrames++
            scaleFactor = (scaleFactor - 0.25f).coerceAtLeast(0.25f)
            if (consecutiveSlowFrames >= slowFramesToPause) {
                pausedUntilMs = nowMs + pauseCooldownMs
                consecutiveSlowFrames = 0
            }
        } else if (frameTimeMs >= slowFrameThresholdMs) {
            consecutiveSlowFrames = 0
            scaleFactor = (scaleFactor - 0.10f).coerceAtLeast(0.30f)
        } else {
            consecutiveSlowFrames = 0
            scaleFactor = (scaleFactor + 0.05f).coerceAtMost(1.0f)
        }
    }

    fun targetDropCount(intensityFraction: Float): Int {
        val base = (maxDrops * intensityFraction.coerceIn(0f, 1f)).roundToInt()
        if (base <= 0) return 0
        return (base * scaleFactor).roundToInt().coerceIn(minDrops.coerceAtMost(base), maxDrops)
    }

    fun reset() {
        scaleFactor = 1.0f
        consecutiveSlowFrames = 0
        pausedUntilMs = 0L
    }

    companion object {
        const val MIN_FRAME_INTERVAL_NS: Long = 33_333_333L
    }
}
