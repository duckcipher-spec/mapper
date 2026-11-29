package com.relicmp.noxora

import com.relicmp.noxora.data.model.GameEntry
import com.relicmp.noxora.data.model.GameProfileData
import com.relicmp.noxora.data.model.MappingNode
import com.relicmp.noxora.data.model.MappingNodeData
import com.relicmp.noxora.data.model.MappingNodeType
import com.relicmp.noxora.data.model.Profile
import com.relicmp.noxora.data.model.toDomainProfile
import com.relicmp.noxora.data.model.toWireData
import com.relicmp.noxora.domain.validator.KeyCodeFormatter
import com.relicmp.noxora.domain.validator.MappingValidator
import com.relicmp.noxora.domain.validator.ValidationResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MappingValidatorTest {

    private val validator = MappingValidator()

    @Test
    fun rejectsDuplicateKeysAcrossMappings() {
        val node1 = MappingNodeData(id = "n1", type = MappingNodeType.CLICK, xNorm = 0.8f, yNorm = 0.7f, keyCode = KeyCodeFormatter.MOUSE_LEFT, slotId = 4)
        val node2 = MappingNodeData(id = "n2", type = MappingNodeType.MACRO, xNorm = 0.7f, yNorm = 0.6f, keyCode = KeyCodeFormatter.MOUSE_RIGHT, slotId = 8)
        val profile = GameProfileData(id = "p1", packageName = GameProfileData.PKG_FREE_FIRE, displayName = "Free Fire", nodes = listOf(node1, node2))

        val dup = validator.validateKeyAssignment(profile, "n2", KeyCodeFormatter.MOUSE_LEFT)
        assertTrue(dup is ValidationResult.DuplicateKey)
        assertEquals("LMB", (dup as ValidationResult.DuplicateKey).keyLabel)

        val unique = validator.validateKeyAssignment(profile, "n2", KeyCodeFormatter.MOUSE_FORWARD)
        assertEquals(ValidationResult.Valid, unique)
    }

    @Test
    fun enforcesSingletonJoystickViewAndTypingMode() {
        val joy = MappingNodeData(id = "j1", type = MappingNodeType.JOYSTICK, xNorm = 0.18f, yNorm = 0.72f, slotId = 3)
        val view = MappingNodeData(id = "v1", type = MappingNodeType.VIEW, xNorm = 0.68f, yNorm = 0.50f, slotId = 1)
        val typing = MappingNodeData(id = "t1", type = MappingNodeType.TYPING_MODE, xNorm = 0.50f, yNorm = 0.20f, keyCode = 50, slotId = 0)
        val nodes = listOf(joy, view, typing)

        assertTrue(validator.validateCanAddType(nodes, MappingNodeType.JOYSTICK) is ValidationResult.SingletonExceeded)
        assertTrue(validator.validateCanAddType(nodes, MappingNodeType.VIEW) is ValidationResult.SingletonExceeded)
        assertTrue(validator.validateCanAddType(nodes, MappingNodeType.TYPING_MODE) is ValidationResult.SingletonExceeded)
        assertEquals(ValidationResult.Valid, validator.validateCanAddType(nodes, MappingNodeType.CLICK))
        assertEquals(ValidationResult.Valid, validator.validateCanAddType(nodes, MappingNodeType.MACRO))
    }

    @Test
    fun allocatesIsolatedMultiTouchSlotsAndValidatesMacroRange() {
        val existing = mutableListOf<MappingNodeData>()
        val viewSlot = validator.allocateIsolatedSlot(existing, MappingNodeType.VIEW)
        existing.add(MappingNodeData(id = "v", type = MappingNodeType.VIEW, xNorm = 0.68f, yNorm = 0.5f, slotId = viewSlot))

        val joySlot = validator.allocateIsolatedSlot(existing, MappingNodeType.JOYSTICK)
        existing.add(MappingNodeData(id = "j", type = MappingNodeType.JOYSTICK, xNorm = 0.18f, yNorm = 0.7f, slotId = joySlot))

        val clickSlot = validator.allocateIsolatedSlot(existing, MappingNodeType.CLICK)
        existing.add(MappingNodeData(id = "c", type = MappingNodeType.CLICK, xNorm = 0.85f, yNorm = 0.75f, keyCode = KeyCodeFormatter.MOUSE_LEFT, slotId = clickSlot))

        val macroSlot = validator.allocateIsolatedSlot(existing, MappingNodeType.MACRO)
        assertNotEquals(viewSlot, joySlot)
        assertNotEquals(joySlot, clickSlot)
        assertNotEquals(clickSlot, macroSlot)
        assertNotEquals(viewSlot, macroSlot)

        val badMacro = MappingNodeData(id = "m", type = MappingNodeType.MACRO, xNorm = 0.8f, yNorm = 0.5f, keyCode = 19, macroIntervalMs = 1500, slotId = macroSlot)
        val profile = GameProfileData(id = "p1", packageName = GameProfileData.PKG_FREE_FIRE, displayName = "Free Fire", nodes = listOf(badMacro))
        assertTrue(validator.validateProfile(profile) is ValidationResult.InvalidMacroInterval)
    }

    @Test
    fun validatesSealedDomainProfileRoundtripAndRules() {
        val domainProfile = Profile(
            id = "dom-1",
            game = GameEntry(GameProfileData.PKG_FREE_FIRE, "Free Fire", installed = true),
            nodes = listOf(
                MappingNode.Joystick(id = "j1", xNorm = 0.18f, yNorm = 0.74f, sizeDp = 120f),
                MappingNode.View(id = "v1", xNorm = 0.66f, yNorm = 0.50f, sizeDp = 56f, editGKeyCode = 34),
                MappingNode.TypingMode(id = "t1", xNorm = 0.50f, yNorm = 0.22f, sizeDp = 52f, toggleKeyCode = 28),
                MappingNode.Click(id = "c1", xNorm = 0.84f, yNorm = 0.72f, sizeDp = 56f, keyCode = KeyCodeFormatter.MOUSE_LEFT, slotId = 4),
                MappingNode.Macro(id = "m1", xNorm = 0.78f, yNorm = 0.58f, sizeDp = 56f, keyCode = 19, intervalMs = 35, slotId = 8)
            ),
            updatedAtMs = 1700000000000L
        )
        assertEquals(ValidationResult.Valid, validator.validateDomainProfile(domainProfile))

        val roundtrip = domainProfile.toWireData().toDomainProfile(installed = true)
        assertEquals(domainProfile.nodes.size, roundtrip.nodes.size)
        assertEquals(domainProfile.game.packageName, roundtrip.game.packageName)

        val dupProfile = domainProfile.copy(
            nodes = domainProfile.nodes + MappingNode.Click(
                id = "c2",
                xNorm = 0.60f,
                yNorm = 0.60f,
                sizeDp = 56f,
                keyCode = 17,
                slotId = 5
            )
        )
        assertTrue(validator.validateDomainProfile(dupProfile) is ValidationResult.DuplicateKey)
    }
}
