package com.relicmp.noxora

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.relicmp.noxora.data.model.GameProfileData
import com.relicmp.noxora.data.model.MappingNodeData
import com.relicmp.noxora.data.model.MappingNodeType
import com.relicmp.noxora.data.model.ProfileExportEnvelope
import com.relicmp.noxora.data.serializer.ProfileImportResult
import com.relicmp.noxora.data.serializer.ProfileSerializer
import com.relicmp.noxora.domain.validator.JoystickDirection
import com.relicmp.noxora.domain.validator.KeyCodeFormatter
import com.relicmp.noxora.domain.validator.MappingValidator
import com.relicmp.noxora.domain.validator.ValidationResult
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = RelicApplication::class)
class MappingAndProfileStage5Test {

    private val validator = MappingValidator()
    private val serializer = ProfileSerializer()

    @Test
    fun validatesUniqueKeysAcrossAddEditJoystickAndImport() {
        val joy = MappingNodeData(
            id = "joy-1",
            type = MappingNodeType.JOYSTICK,
            xNorm = 0.18f,
            yNorm = 0.74f,
            keyUp = 17,
            keyDown = 31,
            keyLeft = 30,
            keyRight = 32,
            slotId = 3
        )
        val clickMmb = MappingNodeData(
            id = "c-mmb",
            type = MappingNodeType.CLICK,
            xNorm = 0.72f,
            yNorm = 0.60f,
            keyCode = KeyCodeFormatter.MOUSE_MIDDLE,
            slotId = 4
        )
        val clickBack = MappingNodeData(
            id = "c-back",
            type = MappingNodeType.CLICK,
            xNorm = 0.80f,
            yNorm = 0.52f,
            keyCode = KeyCodeFormatter.MOUSE_BACK,
            slotId = 5
        )
        val profile = GameProfileData(
            id = "p-keys",
            packageName = GameProfileData.PKG_FREE_FIRE,
            displayName = "Free Fire Keys",
            nodes = listOf(joy, clickMmb, clickBack)
        )

        assertEquals(ValidationResult.Valid, validator.validateProfile(profile))
        assertEquals("MMB", KeyCodeFormatter.labelFor(KeyCodeFormatter.MOUSE_MIDDLE))
        assertEquals("M4-BACK", KeyCodeFormatter.labelFor(KeyCodeFormatter.MOUSE_BACK))
        assertEquals("M5-FWD", KeyCodeFormatter.labelFor(KeyCodeFormatter.MOUSE_FORWARD))

        val dupSingle = validator.validateKeyAssignment(profile, "c-back", KeyCodeFormatter.MOUSE_MIDDLE)
        assertTrue(dupSingle is ValidationResult.DuplicateKey)
        assertEquals("MMB", (dupSingle as ValidationResult.DuplicateKey).keyLabel)

        val dupIntraJoy = validator.validateJoystickKeyAssignment(profile, "joy-1", JoystickDirection.UP, 30)
        assertTrue(dupIntraJoy is ValidationResult.DuplicateKey)
        assertEquals("A", (dupIntraJoy as ValidationResult.DuplicateKey).keyLabel)

        val dupCrossJoy = validator.validateJoystickKeyAssignment(
            profile,
            "joy-1",
            JoystickDirection.RIGHT,
            KeyCodeFormatter.MOUSE_BACK
        )
        assertTrue(dupCrossJoy is ValidationResult.DuplicateKey)

        val validJoyChange = validator.validateJoystickKeyAssignment(profile, "joy-1", JoystickDirection.UP, 23)
        assertEquals(ValidationResult.Valid, validJoyChange)

        val invalidImportProfile = profile.copy(
            nodes = profile.nodes + MappingNodeData(
                id = "c-dup",
                type = MappingNodeType.CLICK,
                xNorm = 0.55f,
                yNorm = 0.55f,
                keyCode = KeyCodeFormatter.MOUSE_BACK,
                slotId = 6
            )
        )
        val rawDupJson = buildSignedEnvelopeJson(invalidImportProfile)
        val importRes = serializer.importFromJson(rawDupJson)
        assertTrue(importRes is ProfileImportResult.Error)
        assertTrue((importRes as ProfileImportResult.Error).reason.contains("duplikat"))
    }

    @Test
    fun enforcesSingletonLimitsOnAddAndImport() {
        val joy1 = MappingNodeData(id = "j1", type = MappingNodeType.JOYSTICK, xNorm = 0.18f, yNorm = 0.72f, slotId = 3)
        val joy2 = MappingNodeData(
            id = "j2",
            type = MappingNodeType.JOYSTICK,
            xNorm = 0.25f,
            yNorm = 0.72f,
            keyUp = 23,
            keyDown = 37,
            keyLeft = 36,
            keyRight = 38,
            slotId = 3
        )
        assertTrue(validator.validateCanAddType(listOf(joy1), MappingNodeType.JOYSTICK) is ValidationResult.SingletonExceeded)

        val twoJoysticks = GameProfileData(
            id = "p-two-joy",
            packageName = GameProfileData.PKG_FREE_FIRE,
            displayName = "Invalid Two Joysticks",
            nodes = listOf(joy1, joy2)
        )
        val importJoy = serializer.importFromJson(buildSignedEnvelopeJson(twoJoysticks))
        assertTrue(importJoy is ProfileImportResult.Error)
        assertTrue((importJoy as ProfileImportResult.Error).reason.contains("JOYSTICK"))

        val twoViews = GameProfileData(
            id = "p-two-view",
            packageName = GameProfileData.PKG_FREE_FIRE,
            displayName = "Invalid Two Views",
            nodes = listOf(
                MappingNodeData(id = "v1", type = MappingNodeType.VIEW, xNorm = 0.65f, yNorm = 0.5f, keyCode = 34, slotId = 1),
                MappingNodeData(id = "v2", type = MappingNodeType.VIEW, xNorm = 0.75f, yNorm = 0.5f, keyCode = 35, slotId = 1)
            )
        )
        assertTrue(serializer.importFromJson(buildSignedEnvelopeJson(twoViews)) is ProfileImportResult.Error)

        val twoTyping = GameProfileData(
            id = "p-two-typing",
            packageName = GameProfileData.PKG_FREE_FIRE,
            displayName = "Invalid Two Typing",
            nodes = listOf(
                MappingNodeData(id = "t1", type = MappingNodeType.TYPING_MODE, xNorm = 0.5f, yNorm = 0.2f, keyCode = 50, slotId = 0),
                MappingNodeData(id = "t2", type = MappingNodeType.TYPING_MODE, xNorm = 0.6f, yNorm = 0.2f, keyCode = 49, slotId = 0)
            )
        )
        assertTrue(serializer.importFromJson(buildSignedEnvelopeJson(twoTyping)) is ProfileImportResult.Error)
    }

    @Test
    fun supportsMultiProfileCreateSelectRenameDeleteAndTwoWayExportImport() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val repo = RelicApplication.from(ctx).container.profileRepository

        val p1 = repo.createProfile("Free Fire Ranked", GameProfileData.PKG_FREE_FIRE)
        val p2 = repo.createProfile("Free Fire CS", GameProfileData.PKG_FREE_FIRE_MAX)
        assertEquals(p2.id, repo.activeProfile.value?.id)
        assertTrue(repo.profiles.value.size >= 2)

        repo.selectActiveProfile(p1.id)
        assertEquals(p1.id, repo.activeProfile.value?.id)

        assertTrue(repo.renameProfile(p1.id, "Free Fire Tournament"))
        assertEquals("Free Fire Tournament", repo.activeProfile.value?.displayName)

        val fullNodes = listOf(
            MappingNodeData(id = "n-click-1", type = MappingNodeType.CLICK, xNorm = 0.84f, yNorm = 0.74f, keyCode = KeyCodeFormatter.MOUSE_LEFT, slotId = 4),
            MappingNodeData(id = "n-click-2", type = MappingNodeType.CLICK, xNorm = 0.72f, yNorm = 0.62f, keyCode = KeyCodeFormatter.MOUSE_BACK, slotId = 5),
            MappingNodeData(id = "n-macro", type = MappingNodeType.MACRO, xNorm = 0.78f, yNorm = 0.52f, keyCode = KeyCodeFormatter.MOUSE_MIDDLE, macroIntervalMs = 25, slotId = 11),
            MappingNodeData(id = "n-joy", type = MappingNodeType.JOYSTICK, xNorm = 0.18f, yNorm = 0.74f, keyUp = 17, keyDown = 31, keyLeft = 30, keyRight = 32, slotId = 3),
            MappingNodeData(id = "n-typing", type = MappingNodeType.TYPING_MODE, xNorm = 0.50f, yNorm = 0.18f, keyCode = 50, slotId = 0),
            MappingNodeData(id = "n-view", type = MappingNodeType.VIEW, xNorm = 0.68f, yNorm = 0.50f, keyCode = 34, slotId = 1)
        )
        val populated = repo.activeProfile.value?.copy(nodes = fullNodes)
        assertNotNull(populated)
        repo.saveProfile(populated ?: p1)

        val exportedJson = repo.exportActiveProfileJson()
        assertNotNull(exportedJson)

        assertTrue(repo.deleteProfile(p1.id))
        assertFalse(repo.profiles.value.any { it.id == p1.id })

        val imported = repo.importProfileJson(exportedJson.orEmpty())
        assertTrue(imported is ProfileImportResult.Success)
        val restored = (imported as ProfileImportResult.Success).profile
        assertEquals("Free Fire Tournament", restored.displayName)
        assertEquals(6, restored.nodes.size)
        assertEquals(KeyCodeFormatter.MOUSE_BACK, restored.nodes.first { it.id == "n-click-2" }.keyCode)
        assertEquals(25, restored.nodes.first { it.id == "n-macro" }.macroIntervalMs)
        assertEquals(3, restored.nodes.first { it.id == "n-joy" }.slotId)
    }

    @Test
    fun persistsOverlayLeftColumnSettingsImmediatelyToDataStore() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val container = RelicApplication.from(ctx).container

        container.profileRepository.updateOverlayConfig {
            it.copy(
                cursorSpeed = 1.8f,
                cursorColorArgb = 0xFF00C2FF.toInt(),
                cursorModelId = 4,
                handleOpacity = 0.65f,
                cursorOpacity = 0.88f,
                hideMappingVisuals = true
            )
        }

        val current = container.profileRepository.overlayConfig.value
        assertEquals(1.8f, current.cursorSpeed, 1e-3f)
        assertEquals(0xFF00C2FF.toInt(), current.cursorColorArgb)
        assertEquals(4, current.cursorModelId)
        assertEquals(0.65f, current.handleOpacity, 1e-3f)
        assertEquals(0.88f, current.cursorOpacity, 1e-3f)
        assertTrue(current.hideMappingVisuals)

        val storedJson = runBlocking {
            container.preferencesDataStore.overlayConfigJsonFlow.first { !it.isNullOrBlank() }
        }
        assertNotNull(storedJson)
        assertTrue(storedJson.orEmpty().contains("\"cursorModelId\":4"))
        assertTrue(storedJson.orEmpty().contains("\"hideMappingVisuals\":true"))
    }

    private fun buildSignedEnvelopeJson(profile: GameProfileData): String {
        val moshi = Moshi.Builder().addLast(KotlinJsonAdapterFactory()).build()
        val profileAdapter = moshi.adapter(GameProfileData::class.java)
        val envelopeAdapter = moshi.adapter(ProfileExportEnvelope::class.java)
        val checksum = serializer.sha256Hex(profileAdapter.toJson(profile))
        return envelopeAdapter.toJson(
            ProfileExportEnvelope(
                schemaVersion = GameProfileData.CURRENT_SCHEMA_VERSION,
                exportedAtMs = 1700000000000L,
                profile = profile,
                sha256Checksum = checksum
            )
        )
    }
}
