package com.relicmp.noxora.data.model

data class GameEntry(
    val packageName: String,
    val displayName: String,
    val installed: Boolean
)

sealed interface MappingNode {
    val id: String
    val xNorm: Float
    val yNorm: Float
    val sizeDp: Float

    data class Click(
        override val id: String,
        override val xNorm: Float,
        override val yNorm: Float,
        override val sizeDp: Float,
        val keyCode: Int,
        val slotId: Int
    ) : MappingNode

    data class Macro(
        override val id: String,
        override val xNorm: Float,
        override val yNorm: Float,
        override val sizeDp: Float,
        val keyCode: Int,
        val intervalMs: Int,
        val slotId: Int
    ) : MappingNode

    data class Joystick(
        override val id: String,
        override val xNorm: Float,
        override val yNorm: Float,
        override val sizeDp: Float,
        val keyUp: Int = 17,
        val keyDown: Int = 31,
        val keyLeft: Int = 30,
        val keyRight: Int = 32,
        val slotId: Int = 3
    ) : MappingNode

    data class TypingMode(
        override val id: String,
        override val xNorm: Float,
        override val yNorm: Float,
        override val sizeDp: Float,
        val toggleKeyCode: Int
    ) : MappingNode

    data class View(
        override val id: String,
        override val xNorm: Float,
        override val yNorm: Float,
        override val sizeDp: Float,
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
    ) : MappingNode

    data class Swipe(
        override val id: String,
        override val xNorm: Float,
        override val yNorm: Float,
        override val sizeDp: Float,
        val keyCode: Int,
        val endXNorm: Float,
        val endYNorm: Float,
        val durationMs: Int,
        val slotId: Int
    ) : MappingNode

    data class RadialMenu(
        override val id: String,
        override val xNorm: Float,
        override val yNorm: Float,
        override val sizeDp: Float,
        val keyCode: Int,
        val slotId: Int
    ) : MappingNode
}

data class Profile(
    val schemaVersion: Int = CURRENT_SCHEMA_VERSION,
    val id: String,
    val game: GameEntry,
    val nodes: List<MappingNode>,
    val visualFilter: VisualFilterConfigData = VisualFilterConfigData(),
    val displayPreset: com.relicmp.noxora.domain.display.DisplayProfilePresetData =
        com.relicmp.noxora.domain.display.DisplayProfilePresetData(),
    val updatedAtMs: Long
) {
    companion object {
        const val CURRENT_SCHEMA_VERSION: Int = 4
    }
}

fun GameProfileData.toDomainProfile(installed: Boolean = true): Profile {
    val mapped = nodes.map { n ->
        when (n.type) {
            MappingNodeType.CLICK -> MappingNode.Click(
                id = n.id,
                xNorm = n.xNorm,
                yNorm = n.yNorm,
                sizeDp = n.sizeDp,
                keyCode = n.keyCode,
                slotId = n.slotId
            )
            MappingNodeType.MACRO -> MappingNode.Macro(
                id = n.id,
                xNorm = n.xNorm,
                yNorm = n.yNorm,
                sizeDp = n.sizeDp,
                keyCode = n.keyCode,
                intervalMs = n.macroIntervalMs,
                slotId = n.slotId
            )
            MappingNodeType.JOYSTICK -> MappingNode.Joystick(
                id = n.id,
                xNorm = n.xNorm,
                yNorm = n.yNorm,
                sizeDp = n.sizeDp,
                keyUp = n.keyUp,
                keyDown = n.keyDown,
                keyLeft = n.keyLeft,
                keyRight = n.keyRight,
                slotId = n.slotId
            )
            MappingNodeType.TYPING_MODE -> MappingNode.TypingMode(
                id = n.id,
                xNorm = n.xNorm,
                yNorm = n.yNorm,
                sizeDp = n.sizeDp,
                toggleKeyCode = n.keyCode
            )
            MappingNodeType.VIEW -> MappingNode.View(
                id = n.id,
                xNorm = n.xNorm,
                yNorm = n.yNorm,
                sizeDp = n.sizeDp,
                sensitivityX = viewConfig.sensitivityX,
                sensitivityY = viewConfig.sensitivityY,
                acceleration = viewConfig.acceleration,
                antiJitterMinCutoff = viewConfig.antiJitterMinCutoff,
                antiJitterBeta = viewConfig.antiJitterBeta,
                aimAssistStrength = viewConfig.aimAssistStrength,
                aimPcEnabled = viewConfig.aimPcEnabled,
                editGKeyCode = viewConfig.editGKeyCode,
                editGHiddenOffset = viewConfig.editGHiddenOffset,
                antiStutterEnabled = viewConfig.antiStutterEnabled,
                joystickExclusionX = viewConfig.joystickExclusionX
            )
            MappingNodeType.SWIPE -> MappingNode.Swipe(
                id = n.id,
                xNorm = n.xNorm,
                yNorm = n.yNorm,
                sizeDp = n.sizeDp,
                keyCode = n.keyCode,
                endXNorm = n.endXNorm,
                endYNorm = n.endYNorm,
                durationMs = n.swipeDurationMs,
                slotId = n.slotId
            )
            MappingNodeType.RADIAL_MENU -> MappingNode.RadialMenu(
                id = n.id,
                xNorm = n.xNorm,
                yNorm = n.yNorm,
                sizeDp = n.sizeDp,
                keyCode = n.keyCode,
                slotId = n.slotId
            )
        }
    }
    return Profile(
        schemaVersion = schemaVersion,
        id = id,
        game = GameEntry(packageName, displayName, installed),
        nodes = mapped,
        visualFilter = visualFilter,
        displayPreset = displayPreset,
        updatedAtMs = updatedAtMs
    )
}

fun Profile.toWireData(): GameProfileData {
    val viewNode = nodes.filterIsInstance<MappingNode.View>().firstOrNull()
    val vc = if (viewNode != null) {
        ViewConfigData(
            sensitivityX = viewNode.sensitivityX,
            sensitivityY = viewNode.sensitivityY,
            acceleration = viewNode.acceleration,
            antiJitterMinCutoff = viewNode.antiJitterMinCutoff,
            antiJitterBeta = viewNode.antiJitterBeta,
            aimAssistStrength = viewNode.aimAssistStrength,
            aimPcEnabled = viewNode.aimPcEnabled,
            editGKeyCode = viewNode.editGKeyCode,
            editGHiddenOffset = viewNode.editGHiddenOffset,
            antiStutterEnabled = viewNode.antiStutterEnabled,
            joystickExclusionX = viewNode.joystickExclusionX
        )
    } else {
        ViewConfigData()
    }
    val wireNodes = nodes.map { n ->
        when (n) {
            is MappingNode.Click -> MappingNodeData(
                id = n.id,
                type = MappingNodeType.CLICK,
                xNorm = n.xNorm,
                yNorm = n.yNorm,
                sizeDp = n.sizeDp,
                keyCode = n.keyCode,
                slotId = n.slotId
            )
            is MappingNode.Macro -> MappingNodeData(
                id = n.id,
                type = MappingNodeType.MACRO,
                xNorm = n.xNorm,
                yNorm = n.yNorm,
                sizeDp = n.sizeDp,
                keyCode = n.keyCode,
                macroIntervalMs = n.intervalMs,
                slotId = n.slotId
            )
            is MappingNode.Joystick -> MappingNodeData(
                id = n.id,
                type = MappingNodeType.JOYSTICK,
                xNorm = n.xNorm,
                yNorm = n.yNorm,
                sizeDp = n.sizeDp,
                keyUp = n.keyUp,
                keyDown = n.keyDown,
                keyLeft = n.keyLeft,
                keyRight = n.keyRight,
                slotId = n.slotId
            )
            is MappingNode.TypingMode -> MappingNodeData(
                id = n.id,
                type = MappingNodeType.TYPING_MODE,
                xNorm = n.xNorm,
                yNorm = n.yNorm,
                sizeDp = n.sizeDp,
                keyCode = n.toggleKeyCode,
                slotId = 0
            )
            is MappingNode.View -> MappingNodeData(
                id = n.id,
                type = MappingNodeType.VIEW,
                xNorm = n.xNorm,
                yNorm = n.yNorm,
                sizeDp = n.sizeDp,
                keyCode = n.editGKeyCode,
                slotId = 1
            )
            is MappingNode.Swipe -> MappingNodeData(
                id = n.id,
                type = MappingNodeType.SWIPE,
                xNorm = n.xNorm,
                yNorm = n.yNorm,
                sizeDp = n.sizeDp,
                keyCode = n.keyCode,
                endXNorm = n.endXNorm,
                endYNorm = n.endYNorm,
                swipeDurationMs = n.durationMs,
                slotId = n.slotId
            )
            is MappingNode.RadialMenu -> MappingNodeData(
                id = n.id,
                type = MappingNodeType.RADIAL_MENU,
                xNorm = n.xNorm,
                yNorm = n.yNorm,
                sizeDp = n.sizeDp,
                keyCode = n.keyCode,
                slotId = n.slotId
            )
        }
    }
    return GameProfileData(
        schemaVersion = schemaVersion,
        id = id,
        packageName = game.packageName,
        displayName = game.displayName,
        nodes = wireNodes,
        viewConfig = vc,
        visualFilter = visualFilter,
        displayPreset = displayPreset,
        updatedAtMs = updatedAtMs
    )
}
