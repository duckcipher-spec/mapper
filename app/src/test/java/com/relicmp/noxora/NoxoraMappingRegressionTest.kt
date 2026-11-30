package com.relicmp.noxora

import android.view.WindowManager
import com.relicmp.noxora.core.overlay.OverlayWindowController
import com.relicmp.noxora.data.model.GameProfileData
import com.relicmp.noxora.data.model.MappingNodeData
import com.relicmp.noxora.data.model.MappingNodeType
import com.relicmp.noxora.data.serializer.ProfileImportResult
import com.relicmp.noxora.data.serializer.ProfileSerializer
import com.relicmp.noxora.domain.validator.KeyCodeFormatter
import com.relicmp.noxora.domain.validator.MappingValidator
import com.relicmp.noxora.domain.validator.ValidationResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class NoxoraMappingRegressionTest {

    private val validator = MappingValidator()
    private val serializer = ProfileSerializer()

    @Test
    fun multipleClickNodesAllocateUniqueIsolatedSlotsWithoutCollision() {
        val nodes = mutableListOf<MappingNodeData>()
        for (i in 0 until 12) {
            val slot = validator.allocateIsolatedSlot(nodes, MappingNodeType.CLICK)
            nodes.add(
                MappingNodeData(
                    id = UUID.randomUUID().toString(),
                    type = MappingNodeType.CLICK,
                    xNorm = 0.2f + i * 0.04f,
                    yNorm = 0.5f,
                    keyCode = 2 + i,
                    slotId = slot
                )
            )
        }
        assertEquals(12, nodes.map { it.id }.toSet().size)
        assertEquals(12, nodes.map { it.slotId }.toSet().size)
        val profile = GameProfileData(
            id = "p-multi",
            packageName = GameProfileData.PKG_FREE_FIRE,
            displayName = "Multi Click Test",
            nodes = nodes
        )
        assertEquals(ValidationResult.Valid, validator.validateProfile(profile))
    }

    @Test
    fun keyRemappingFromRToCUpdatesLabelAndValidatesCleanly() {
        val nodeR = MappingNodeData(
            id = "node-r",
            type = MappingNodeType.CLICK,
            xNorm = 0.7f,
            yNorm = 0.3f,
            keyCode = 19,
            slotId = 4
        )
        assertEquals("R", KeyCodeFormatter.labelFor(nodeR.keyCode))
        val profile = GameProfileData(
            id = "p-remap",
            packageName = GameProfileData.PKG_FREE_FIRE,
            displayName = "Remap Test",
            nodes = listOf(nodeR)
        )
        assertEquals(ValidationResult.Valid, validator.validateKeyAssignment(profile, "node-r", 46))
        val updated = profile.copy(nodes = profile.nodes.map { it.copy(keyCode = 46) })
        assertEquals("C", KeyCodeFormatter.labelFor(updated.nodes.first().keyCode))
        assertEquals(24, KeyCodeFormatter.fromAndroidKeyCode(android.view.KeyEvent.KEYCODE_O))
        assertEquals("O", KeyCodeFormatter.labelFor(24))

        val json = serializer.exportToJson(updated)
        val imported = serializer.importFromJson(json)
        assertTrue(imported is ProfileImportResult.Success)
        assertEquals(46, (imported as ProfileImportResult.Success).profile.nodes.first().keyCode)
    }

    @Test
    fun overlayPassThroughAndPanelFlagsDoNotBlockBackgroundTouches() {
        val cursorFlags = OverlayWindowController.cursorWindowFlags()
        assertTrue((cursorFlags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE) != 0)
        assertTrue((cursorFlags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE) != 0)

        val filterFlags = OverlayWindowController.filterWindowFlags()
        assertTrue((filterFlags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE) != 0)
        assertTrue((filterFlags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE) != 0)

        val panelNonFocus = OverlayWindowController.panelWindowFlags(focusable = false)
        assertTrue((panelNonFocus and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE) != 0)
        assertTrue((panelNonFocus and WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL) != 0)
    }
}
