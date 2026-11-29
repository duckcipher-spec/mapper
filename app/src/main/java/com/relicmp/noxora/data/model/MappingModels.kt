package com.relicmp.noxora.data.model

import com.squareup.moshi.JsonClass

enum class MappingNodeType {
    CLICK,
    MACRO,
    VIEW,
    JOYSTICK,
    TYPING_MODE
}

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
    val slotId: Int = 4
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
    val joystickExclusionX: Float = 0.36f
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
    val autoReconnectDaemon: Boolean = true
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
