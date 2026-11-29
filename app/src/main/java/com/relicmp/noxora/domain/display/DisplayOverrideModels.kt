package com.relicmp.noxora.domain.display

import com.squareup.moshi.JsonClass
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

enum class DisplayPresetId(
    val id: String,
    val label: String,
    val scaleFactor: Float?
) {
    ORIGINAL("original", "Asli", 1.0f),
    PCT_90("pct_90", "90%", 0.90f),
    PCT_80("pct_80", "80%", 0.80f),
    PCT_70("pct_70", "70%", 0.70f),
    PCT_60("pct_60", "60%", 0.60f),
    PCT_50("pct_50", "50%", 0.50f),
    CUSTOM("custom", "Kustom", null);

    companion object {
        fun fromId(raw: String): DisplayPresetId {
            return entries.firstOrNull { it.id.equals(raw, ignoreCase = true) } ?: ORIGINAL
        }
    }
}

@JsonClass(generateAdapter = true)
data class DisplayProfilePresetData(
    val presetId: String = DisplayPresetId.ORIGINAL.id,
    val customWidth: Int = 0,
    val customHeight: Int = 0,
    val densityDpi: Int = 0,
    val applyOnLaunch: Boolean = false
)

@JsonClass(generateAdapter = true)
data class DisplayBackupState(
    val dirty: Boolean = false,
    val originalWidth: Int = 0,
    val originalHeight: Int = 0,
    val originalDensity: Int = 0,
    val activeWidth: Int = 0,
    val activeHeight: Int = 0,
    val activeDensity: Int = 0,
    val restoreOnGameExit: Boolean = true
)

data class WmSizeOutput(
    val physicalWidth: Int = 0,
    val physicalHeight: Int = 0,
    val overrideWidth: Int? = null,
    val overrideHeight: Int? = null
) {
    val activeWidth: Int get() = overrideWidth ?: physicalWidth
    val activeHeight: Int get() = overrideHeight ?: physicalHeight
}

data class WmDensityOutput(
    val physicalDensity: Int = 0,
    val overrideDensity: Int? = null
) {
    val activeDensity: Int get() = overrideDensity ?: physicalDensity
}

sealed interface DisplayValidationResult {
    data class Valid(
        val width: Int,
        val height: Int,
        val density: Int,
        val smallestWidthDp: Float
    ) : DisplayValidationResult

    data class Invalid(val reason: String) : DisplayValidationResult
}

object WmOutputParser {

    fun parseSize(raw: String): WmSizeOutput {
        var physW = 0
        var physH = 0
        var ovW: Int? = null
        var ovH: Int? = null
        for (line in raw.lineSequence()) {
            val trimmed = line.trim()
            val colon = trimmed.indexOf(':')
            if (colon < 0) continue
            val lower = trimmed.lowercase()
            val valuePart = trimmed.substring(colon + 1)
            val dims = valuePart.split(Regex("\\s+")).firstNotNullOfOrNull { parseDimsToken(it) }
                ?: continue
            if (lower.startsWith("physical") && physW == 0) {
                physW = dims.first
                physH = dims.second
            } else if (lower.startsWith("override")) {
                ovW = dims.first
                ovH = dims.second
            }
        }
        return WmSizeOutput(physW, physH, ovW, ovH)
    }

    fun parseDensity(raw: String): WmDensityOutput {
        var physDpi = 0
        var ovDpi: Int? = null
        for (line in raw.lineSequence()) {
            val trimmed = line.trim()
            val colon = trimmed.indexOf(':')
            if (colon < 0) continue
            val lower = trimmed.lowercase()
            val valuePart = trimmed.substring(colon + 1)
            val dpi = parseFirstPositiveInt(valuePart) ?: continue
            if (lower.startsWith("physical") && physDpi == 0) {
                physDpi = dpi
            } else if (lower.startsWith("override")) {
                ovDpi = dpi
            }
        }
        return WmDensityOutput(physDpi, ovDpi)
    }

    private fun parseDimsToken(token: String): Pair<Int, Int>? {
        val cleaned = token.trim { !it.isDigit() && it != 'x' && it != 'X' }
        val parts = cleaned.split('x', 'X')
        if (parts.size != 2) return null
        val w = parts[0].toIntOrNull() ?: return null
        val h = parts[1].toIntOrNull() ?: return null
        if (w < 160 || h < 160) return null
        return w to h
    }

    private fun parseFirstPositiveInt(text: String): Int? {
        for (tok in text.trim().split(Regex("\\s+"))) {
            val digits = tok.takeWhile { it.isDigit() }
            val v = digits.toIntOrNull()
            if (v != null && v > 0) return v
        }
        return null
    }
}

object DisplaySafetyValidator {
    const val MIN_DIMENSION_PX: Int = 320
    const val MIN_DENSITY_DPI: Int = 120
    const val MAX_DENSITY_DPI: Int = 800
    const val MIN_SMALLEST_WIDTH_DP: Float = 320f
    const val MAX_ASPECT_DRIFT: Double = 0.15

    fun computeSmallestWidthDp(width: Int, height: Int, densityDpi: Int): Float {
        if (width <= 0 || height <= 0 || densityDpi <= 0) return 0f
        val shortSide = min(width, height).toFloat()
        return shortSide * 160f / densityDpi.toFloat()
    }

    fun computePresetDimensions(
        physWidth: Int,
        physHeight: Int,
        preset: DisplayPresetId
    ): Pair<Int, Int> {
        val factor = preset.scaleFactor ?: return physWidth to physHeight
        if (preset == DisplayPresetId.ORIGINAL) {
            return physWidth to physHeight
        }
        val rawW = (physWidth * factor).roundToInt()
        val rawH = (physHeight * factor).roundToInt()
        val alignedW = alignMultipleOf8(rawW).coerceAtLeast(MIN_DIMENSION_PX)
        val alignedH = alignMultipleOf8(rawH).coerceAtLeast(MIN_DIMENSION_PX)
        return alignedW to alignedH
    }

    fun computeSafeProportionalDensity(
        physWidth: Int,
        physHeight: Int,
        physDensity: Int,
        targetWidth: Int,
        targetHeight: Int
    ): Int {
        if (physWidth <= 0 || physHeight <= 0 || physDensity <= 0) return physDensity.coerceIn(MIN_DENSITY_DPI, MAX_DENSITY_DPI)
        val scale = min(targetWidth, targetHeight).toFloat() / min(physWidth, physHeight).toFloat()
        val rawDpi = (physDensity * scale).roundToInt()
        val maxAllowedFor320Dp = ((min(targetWidth, targetHeight) * 160f) / MIN_SMALLEST_WIDTH_DP).toInt()
        val snapped = ((rawDpi + 5) / 10) * 10
        return snapped.coerceAtMost(maxAllowedFor320Dp).coerceIn(MIN_DENSITY_DPI, MAX_DENSITY_DPI)
    }

    fun validate(
        physWidth: Int,
        physHeight: Int,
        physDensity: Int,
        reqWidth: Int,
        reqHeight: Int,
        reqDensity: Int
    ): DisplayValidationResult {
        if (physWidth < MIN_DIMENSION_PX || physHeight < MIN_DIMENSION_PX || physDensity < MIN_DENSITY_DPI) {
            return DisplayValidationResult.Invalid("Metrik layar fisik perangkat belum terbaca.")
        }
        val isSizeReset = reqWidth == 0 && reqHeight == 0
        val effW: Int
        val effH: Int
        if (isSizeReset) {
            effW = physWidth
            effH = physHeight
        } else {
            if (reqWidth < MIN_DIMENSION_PX || reqHeight < MIN_DIMENSION_PX) {
                return DisplayValidationResult.Invalid(
                    "Resolusi terlalu kecil (minimal ${MIN_DIMENSION_PX}px di kedua sisi)."
                )
            }
            val maxDim = max(physWidth, physHeight) * 2
            if (reqWidth > maxDim || reqHeight > maxDim) {
                return DisplayValidationResult.Invalid(
                    "Resolusi melebihi batas aman perangkat (maksimal ${maxDim}px)."
                )
            }
            val physRatio = max(physWidth, physHeight).toDouble() / min(physWidth, physHeight).toDouble()
            val reqRatio = max(reqWidth, reqHeight).toDouble() / min(reqWidth, reqHeight).toDouble()
            val drift = abs(reqRatio - physRatio) / physRatio
            if (drift > MAX_ASPECT_DRIFT) {
                return DisplayValidationResult.Invalid(
                    "Rasio layar menyimpang lebih dari 15% dari rasio fisik perangkat."
                )
            }
            effW = reqWidth
            effH = reqHeight
        }

        val effDpi = if (reqDensity == 0) {
            physDensity
        } else {
            if (reqDensity !in MIN_DENSITY_DPI..MAX_DENSITY_DPI) {
                return DisplayValidationResult.Invalid(
                    "Density harus berada pada rentang $MIN_DENSITY_DPI–$MAX_DENSITY_DPI dpi."
                )
            }
            reqDensity
        }

        val swDp = computeSmallestWidthDp(effW, effH, effDpi)
        if (swDp < MIN_SMALLEST_WIDTH_DP) {
            return DisplayValidationResult.Invalid(
                "Kombinasi ditolak: smallestWidth ${"%.0f".format(swDp)}dp (< 320dp) berisiko merusak UI sistem. Turunkan density atau naikkan resolusi."
            )
        }
        return DisplayValidationResult.Valid(effW, effH, effDpi, swDp)
    }

    private fun alignMultipleOf8(value: Int): Int {
        val rem = value % 8
        return if (rem >= 4) value + (8 - rem) else value - rem
    }
}
