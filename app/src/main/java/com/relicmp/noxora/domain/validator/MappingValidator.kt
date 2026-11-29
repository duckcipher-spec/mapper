package com.relicmp.noxora.domain.validator

import com.relicmp.noxora.data.model.GameProfileData
import com.relicmp.noxora.data.model.MappingNodeData
import com.relicmp.noxora.data.model.MappingNodeType
import com.relicmp.noxora.data.model.Profile
import com.relicmp.noxora.data.model.toWireData

sealed interface ValidationResult {
    data object Valid : ValidationResult
    data class DuplicateKey(val keyCode: Int, val keyLabel: String, val conflictingNodeId: String) : ValidationResult
    data class SingletonExceeded(val type: MappingNodeType) : ValidationResult
    data class InvalidMacroInterval(val intervalMs: Int) : ValidationResult
}

enum class JoystickDirection {
    UP,
    DOWN,
    LEFT,
    RIGHT
}

object KeyCodeFormatter {
    const val MOUSE_LEFT = 0x110
    const val MOUSE_RIGHT = 0x111
    const val MOUSE_MIDDLE = 0x112
    const val MOUSE_BACK = 0x113
    const val MOUSE_FORWARD = 0x114
    const val MOUSE_WHEEL_UP = 0x120
    const val MOUSE_WHEEL_DOWN = 0x121

    private val linuxKeyNames = mapOf(
        0 to "NONE",
        1 to "ESC",
        2 to "1", 3 to "2", 4 to "3", 5 to "4", 6 to "5",
        7 to "6", 8 to "7", 9 to "8", 10 to "9", 11 to "0",
        12 to "-", 13 to "=", 14 to "BKSP", 15 to "TAB",
        16 to "Q", 17 to "W", 18 to "E", 19 to "R", 20 to "T",
        21 to "Y", 22 to "U", 23 to "I", 24 to "O", 25 to "P",
        26 to "[", 27 to "]", 28 to "ENTER", 29 to "LCTRL",
        30 to "A", 31 to "S", 32 to "D", 33 to "F", 34 to "G",
        35 to "H", 36 to "J", 37 to "K", 38 to "L",
        39 to ";", 40 to "'", 41 to "`", 42 to "LSHIFT", 43 to "\\",
        44 to "Z", 45 to "X", 46 to "C", 47 to "V", 48 to "B",
        49 to "N", 50 to "M", 51 to ",", 52 to ".", 53 to "/",
        54 to "RSHIFT", 56 to "LALT", 57 to "SPACE", 58 to "CAPS",
        59 to "F1", 60 to "F2", 61 to "F3", 62 to "F4", 63 to "F5", 64 to "F6",
        65 to "F7", 66 to "F8", 67 to "F9", 68 to "F10", 87 to "F11", 88 to "F12",
        97 to "RCTRL", 100 to "RALT",
        103 to "UP", 105 to "LEFT", 106 to "RIGHT", 108 to "DOWN",
        MOUSE_LEFT to "LMB",
        MOUSE_RIGHT to "RMB",
        MOUSE_MIDDLE to "MMB",
        MOUSE_BACK to "M4-BACK",
        MOUSE_FORWARD to "M5-FWD",
        MOUSE_WHEEL_UP to "WHEEL-UP",
        MOUSE_WHEEL_DOWN to "WHEEL-DN"
    )

    fun labelFor(keyCode: Int): String = linuxKeyNames[keyCode] ?: "KEY-$keyCode"

    fun fromAndroidKeyCode(androidKeyCode: Int): Int = when (androidKeyCode) {
        android.view.KeyEvent.KEYCODE_ESCAPE -> 1
        android.view.KeyEvent.KEYCODE_1 -> 2
        android.view.KeyEvent.KEYCODE_2 -> 3
        android.view.KeyEvent.KEYCODE_3 -> 4
        android.view.KeyEvent.KEYCODE_4 -> 5
        android.view.KeyEvent.KEYCODE_5 -> 6
        android.view.KeyEvent.KEYCODE_6 -> 7
        android.view.KeyEvent.KEYCODE_7 -> 8
        android.view.KeyEvent.KEYCODE_8 -> 9
        android.view.KeyEvent.KEYCODE_9 -> 10
        android.view.KeyEvent.KEYCODE_0 -> 11
        android.view.KeyEvent.KEYCODE_MINUS -> 12
        android.view.KeyEvent.KEYCODE_EQUALS -> 13
        android.view.KeyEvent.KEYCODE_DEL -> 14
        android.view.KeyEvent.KEYCODE_TAB -> 15
        android.view.KeyEvent.KEYCODE_Q -> 16
        android.view.KeyEvent.KEYCODE_W -> 17
        android.view.KeyEvent.KEYCODE_E -> 18
        android.view.KeyEvent.KEYCODE_R -> 19
        android.view.KeyEvent.KEYCODE_T -> 20
        android.view.KeyEvent.KEYCODE_Y -> 21
        android.view.KeyEvent.KEYCODE_U -> 22
        android.view.KeyEvent.KEYCODE_I -> 23
        android.view.KeyEvent.KEYCODE_O -> 24
        android.view.KeyEvent.KEYCODE_P -> 25
        android.view.KeyEvent.KEYCODE_LEFT_BRACKET -> 26
        android.view.KeyEvent.KEYCODE_RIGHT_BRACKET -> 27
        android.view.KeyEvent.KEYCODE_ENTER -> 28
        android.view.KeyEvent.KEYCODE_CTRL_LEFT -> 29
        android.view.KeyEvent.KEYCODE_A -> 30
        android.view.KeyEvent.KEYCODE_S -> 31
        android.view.KeyEvent.KEYCODE_D -> 32
        android.view.KeyEvent.KEYCODE_F -> 33
        android.view.KeyEvent.KEYCODE_G -> 34
        android.view.KeyEvent.KEYCODE_H -> 35
        android.view.KeyEvent.KEYCODE_J -> 36
        android.view.KeyEvent.KEYCODE_K -> 37
        android.view.KeyEvent.KEYCODE_L -> 38
        android.view.KeyEvent.KEYCODE_SEMICOLON -> 39
        android.view.KeyEvent.KEYCODE_APOSTROPHE -> 40
        android.view.KeyEvent.KEYCODE_GRAVE -> 41
        android.view.KeyEvent.KEYCODE_SHIFT_LEFT -> 42
        android.view.KeyEvent.KEYCODE_BACKSLASH -> 43
        android.view.KeyEvent.KEYCODE_Z -> 44
        android.view.KeyEvent.KEYCODE_X -> 45
        android.view.KeyEvent.KEYCODE_C -> 46
        android.view.KeyEvent.KEYCODE_V -> 47
        android.view.KeyEvent.KEYCODE_B -> 48
        android.view.KeyEvent.KEYCODE_N -> 49
        android.view.KeyEvent.KEYCODE_M -> 50
        android.view.KeyEvent.KEYCODE_COMMA -> 51
        android.view.KeyEvent.KEYCODE_PERIOD -> 52
        android.view.KeyEvent.KEYCODE_SLASH -> 53
        android.view.KeyEvent.KEYCODE_SHIFT_RIGHT -> 54
        android.view.KeyEvent.KEYCODE_ALT_LEFT -> 56
        android.view.KeyEvent.KEYCODE_SPACE -> 57
        android.view.KeyEvent.KEYCODE_CAPS_LOCK -> 58
        android.view.KeyEvent.KEYCODE_F1 -> 59
        android.view.KeyEvent.KEYCODE_F2 -> 60
        android.view.KeyEvent.KEYCODE_F3 -> 61
        android.view.KeyEvent.KEYCODE_F4 -> 62
        android.view.KeyEvent.KEYCODE_F5 -> 63
        android.view.KeyEvent.KEYCODE_F6 -> 64
        android.view.KeyEvent.KEYCODE_F7 -> 65
        android.view.KeyEvent.KEYCODE_F8 -> 66
        android.view.KeyEvent.KEYCODE_F9 -> 67
        android.view.KeyEvent.KEYCODE_F10 -> 68
        android.view.KeyEvent.KEYCODE_F11 -> 87
        android.view.KeyEvent.KEYCODE_F12 -> 88
        android.view.KeyEvent.KEYCODE_CTRL_RIGHT -> 97
        android.view.KeyEvent.KEYCODE_ALT_RIGHT -> 100
        android.view.KeyEvent.KEYCODE_DPAD_UP -> 103
        android.view.KeyEvent.KEYCODE_DPAD_LEFT -> 105
        android.view.KeyEvent.KEYCODE_DPAD_RIGHT -> 106
        android.view.KeyEvent.KEYCODE_DPAD_DOWN -> 108
        else -> androidKeyCode
    }
}

class MappingValidator {

    fun validateCanAddType(nodes: List<MappingNodeData>, type: MappingNodeType): ValidationResult {
        val singletonTypes = setOf(MappingNodeType.JOYSTICK, MappingNodeType.VIEW, MappingNodeType.TYPING_MODE)
        if (type in singletonTypes && nodes.any { it.type == type }) {
            return ValidationResult.SingletonExceeded(type)
        }
        return ValidationResult.Valid
    }

    fun validateKeyAssignment(
        profile: GameProfileData,
        targetNodeId: String,
        candidateKeyCode: Int
    ): ValidationResult {
        if (candidateKeyCode == 0) return ValidationResult.Valid
        if (profile.viewConfig.editGKeyCode == candidateKeyCode) {
            val viewNode = profile.nodes.firstOrNull { it.type == MappingNodeType.VIEW }
            if (viewNode == null || viewNode.id != targetNodeId) {
                return ValidationResult.DuplicateKey(
                    keyCode = candidateKeyCode,
                    keyLabel = KeyCodeFormatter.labelFor(candidateKeyCode),
                    conflictingNodeId = viewNode?.id ?: "EDIT_G"
                )
            }
        }
        for (node in profile.nodes) {
            if (node.id == targetNodeId) continue
            val usedKeys = extractKeys(node)
            if (candidateKeyCode in usedKeys) {
                return ValidationResult.DuplicateKey(
                    keyCode = candidateKeyCode,
                    keyLabel = KeyCodeFormatter.labelFor(candidateKeyCode),
                    conflictingNodeId = node.id
                )
            }
        }
        return ValidationResult.Valid
    }

    fun validateJoystickKeyAssignment(
        profile: GameProfileData,
        targetNodeId: String,
        direction: JoystickDirection,
        candidateKeyCode: Int
    ): ValidationResult {
        val crossNode = validateKeyAssignment(profile, targetNodeId, candidateKeyCode)
        if (crossNode !is ValidationResult.Valid) {
            return crossNode
        }
        if (candidateKeyCode == 0) return ValidationResult.Valid
        val joy = profile.nodes.firstOrNull { it.id == targetNodeId && it.type == MappingNodeType.JOYSTICK }
            ?: return ValidationResult.Valid
        val otherDirs = buildList {
            if (direction != JoystickDirection.UP) add(joy.keyUp)
            if (direction != JoystickDirection.DOWN) add(joy.keyDown)
            if (direction != JoystickDirection.LEFT) add(joy.keyLeft)
            if (direction != JoystickDirection.RIGHT) add(joy.keyRight)
        }
        if (candidateKeyCode in otherDirs) {
            return ValidationResult.DuplicateKey(
                keyCode = candidateKeyCode,
                keyLabel = KeyCodeFormatter.labelFor(candidateKeyCode),
                conflictingNodeId = joy.id
            )
        }
        return ValidationResult.Valid
    }

    fun validateProfile(profile: GameProfileData): ValidationResult {
        if (profile.nodes.count { it.type == MappingNodeType.JOYSTICK } > 1) {
            return ValidationResult.SingletonExceeded(MappingNodeType.JOYSTICK)
        }
        if (profile.nodes.count { it.type == MappingNodeType.VIEW } > 1) {
            return ValidationResult.SingletonExceeded(MappingNodeType.VIEW)
        }
        if (profile.nodes.count { it.type == MappingNodeType.TYPING_MODE } > 1) {
            return ValidationResult.SingletonExceeded(MappingNodeType.TYPING_MODE)
        }
        val seenKeys = mutableMapOf<Int, String>()
        for (node in profile.nodes) {
            if (node.type == MappingNodeType.MACRO && node.macroIntervalMs !in 1..1000) {
                return ValidationResult.InvalidMacroInterval(node.macroIntervalMs)
            }
            for (code in extractKeys(node)) {
                if (code == 0) continue
                val existing = seenKeys.putIfAbsent(code, node.id)
                if (existing != null) {
                    return ValidationResult.DuplicateKey(
                        keyCode = code,
                        keyLabel = KeyCodeFormatter.labelFor(code),
                        conflictingNodeId = existing
                    )
                }
            }
        }
        return ValidationResult.Valid
    }

    fun validateDomainProfile(profile: Profile): ValidationResult {
        return validateProfile(profile.toWireData())
    }

    fun allocateIsolatedSlot(existing: List<MappingNodeData>, type: MappingNodeType): Int {
        return when (type) {
            MappingNodeType.VIEW -> 1
            MappingNodeType.JOYSTICK -> 3
            MappingNodeType.TYPING_MODE -> 0
            MappingNodeType.CLICK, MappingNodeType.SWIPE, MappingNodeType.RADIAL_MENU -> {
                val used = existing.map { it.slotId }.toSet()
                val pool = (4..10).toList() + (16..31).toList()
                pool.firstOrNull { it !in used } ?: 4
            }
            MappingNodeType.MACRO -> {
                val used = existing.map { it.slotId }.toSet()
                (11..14).firstOrNull { it !in used } ?: 11
            }
        }
    }

    private fun extractKeys(node: MappingNodeData): List<Int> = when (node.type) {
        MappingNodeType.JOYSTICK -> listOf(node.keyUp, node.keyDown, node.keyLeft, node.keyRight)
        MappingNodeType.CLICK, MappingNodeType.MACRO, MappingNodeType.TYPING_MODE, MappingNodeType.VIEW,
        MappingNodeType.SWIPE, MappingNodeType.RADIAL_MENU ->
            listOf(node.keyCode)
    }
}
