package com.relicmp.noxora.data.model

import com.squareup.moshi.JsonClass

enum class MappingNodeType {
    CLICK,
    MACRO,
    VIEW,
    JOYSTICK,
    TYPING_MODE,
    SWIPE,
    RADIAL_MENU
}

@JsonClass(generateAdapter = true)
data class MacroStepData(
    val keyCode: Int = 0,
    val xNorm: Float = 0.5f,
    val yNorm: Float = 0.5f,
    val delayMs: Int = 40,
    val holdMs: Int = 30
)

@JsonClass(generateAdapter = true)
data class RadialActionData(
    val label: String,
    val xNorm: Float,
    val yNorm: Float,
    val keyCode: Int = 0
)

@JsonClass(generateAdapter = true)
data class CrosshairConfigData(
    val enabled: Boolean = false,
    val shape: String = "CROSS_DOT",
    val colorArgb: Int = 0xFF00FF88.toInt(),
    val sizeDp: Float = 18f,
    val thicknessDp: Float = 2f,
    val showOnlyInViewMode: Boolean = true,
    val offsetXDp: Float = 0f,
    val offsetYDp: Float = 0f,
    val opacity: Float = 0.95f,
    val fireFeedbackEnabled: Boolean = false,
    val rgbPulseEnabled: Boolean = false
)

@JsonClass(generateAdapter = true)
data class MappingNodeData(
    val id: String,
    val type: MappingNodeType,
    val xNorm: Float,
    val yNorm: Float,
    val sizeDp: Float = 56f,
    val keyCode: Int = 0,
    val keyUp: Int = 17,
    val keyDown: Int = 31,
    val keyLeft: Int = 30,
    val keyRight: Int = 32,
    val macroIntervalMs: Int = 40,
    val slotId: Int = 4,
    val modifierKeyCode: Int = 0,
    val holdKeyCode: Int = 0,
    val doubleTapKeyCode: Int = 0,
    val turboEnabled: Boolean = false,
    val turboIntervalMs: Int = 55,
    val turboJitterMs: Int = 10,
    val endXNorm: Float = -1f,
    val endYNorm: Float = -1f,
    val swipeDurationMs: Int = 120,
    val macroSteps: List<MacroStepData> = emptyList(),
    val silentWalkKeyCode: Int = 0,
    val silentWalkRadiusRatio: Float = 0.48f,
    val customLabel: String = "",
    val customColorArgb: Int = 0
)

@JsonClass(generateAdapter = true)
data class ViewConfigData(
    val sensitivityX: Float = 4.5f,
    val sensitivityY: Float = 4.0f,
    val acceleration: Float = 0.25f,
    val antiJitterMinCutoff: Float = 1.4f,
    val antiJitterBeta: Float = 0.02f,
    val aimAssistStrength: Float = 0.35f,
    val aimPcEnabled: Boolean = true,
    val editGKeyCode: Int = 34,
    val editGHiddenOffset: Float = 0.5f,
    val antiStutterEnabled: Boolean = true,
    val joystickExclusionX: Float = 0.36f,
    val adsKeyCode: Int = 0x111,
    val adsSensitivityMultiplier: Float = 0.65f,
    val yDragBoost: Float = 1.0f
)

@JsonClass(generateAdapter = true)
data class OverlayCursorConfig(
    val cursorSpeed: Float = 1.0f,
    val cursorColorArgb: Int = 0xFFFF8A14.toInt(),
    val cursorModelId: Int = 0,
    val handleOpacity: Float = 0.92f,
    val cursorOpacity: Float = 0.96f,
    val hideMappingVisuals: Boolean = false,
    val batterySaverEnabled: Boolean = false,
    val wakeLockEnabled: Boolean = true,
    val autoReconnectDaemon: Boolean = true,
    val crosshair: CrosshairConfigData = CrosshairConfigData(),
    val keystrokeHudEnabled: Boolean = false,
    val telemetryHudEnabled: Boolean = false,
    val stealthHudEnabled: Boolean = false,
    val matchTimerEnabled: Boolean = false,
    val matchTimerSeconds: Int = 60,
    val themeAccentArgb: Int = 0xFFFF8A14.toInt(),
    val languageCode: String = "id",
    val daemonLaunchMode: String = "ADB",
    val onboardingCompleted: Boolean = false,
    val autoBackupEnabled: Boolean = true,
    val floatingIconSizeDp: Float = 52f,
    val panelSizeMode: String = "STANDARD",
    val panelOpacity: Float = 1.0f,
    val snapToEdgeEnabled: Boolean = true,
    val floatingX: Int = -1,
    val floatingY: Int = -1,
    val favoriteFeatureIds: List<String> = emptyList(),
    val recentFeatureIds: List<String> = emptyList(),
    val homeGridMode: Boolean = false,
    val lastBackupAtMs: Long = 0L,
    val mouseCpiEstimate: Int = 800,
    val snapGridEnabled: Boolean = false,
    val touchIndicatorEnabled: Boolean = false,
    val editGHapticEnabled: Boolean = true,
    val crosshairHotkey: Int = 62
)

@JsonClass(generateAdapter = true)
data class VisualFilterConfigData(
    val enabled: Boolean = false,
    val presetId: String = "none",
    val intensity: Int = 60
)

@JsonClass(generateAdapter = true)
data class GameProfileData(
    val schemaVersion: Int = CURRENT_SCHEMA_VERSION,
    val id: String,
    val packageName: String,
    val displayName: String,
    val nodes: List<MappingNodeData> = emptyList(),
    val viewConfig: ViewConfigData = ViewConfigData(),
    val visualFilter: VisualFilterConfigData = VisualFilterConfigData(),
    val displayPreset: com.relicmp.noxora.domain.display.DisplayProfilePresetData =
        com.relicmp.noxora.domain.display.DisplayProfilePresetData(),
    val quickSwitchKeyCode: Int = 0,
    val autoSwitchOnGameForeground: Boolean = true,
    val mouseDeviceFilter: String = "",
    val radialItems: List<RadialActionData> = emptyList(),
    val pinned: Boolean = false,
    val genreTag: String = "AUTO",
    val lastPlayedAtMs: Long = 0L,
    val autoDndOnLaunch: Boolean = false,
    val isGlobalFallback: Boolean = false,
    val updatedAtMs: Long = System.currentTimeMillis()
) {
    companion object {
        const val CURRENT_SCHEMA_VERSION: Int = 4
        const val PKG_FREE_FIRE: String = "com.dts.freefireth"
        const val PKG_FREE_FIRE_MAX: String = "com.dts.freefiremax"
    }
}

@JsonClass(generateAdapter = true)
data class ProfileExportEnvelope(
    val schemaVersion: Int,
    val exportedAtMs: Long,
    val profile: GameProfileData,
    val sha256Checksum: String
)

enum class LogCategory {
    CRASH,
    VIEW,
    SETTING,
    MAPPING,
    INPUT,
    DAEMON,
    CONNECTION
}

data class LogEntry(
    val timestampMs: Long,
    val category: LogCategory,
    val level: String,
    val tag: String,
    val message: String
)
