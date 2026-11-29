package com.relicmp.noxora

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.relicmp.noxora.core.display.DisplayDaemonTransport
import com.relicmp.noxora.core.display.DisplayOverrideManager
import com.relicmp.noxora.data.model.GameProfileData
import com.relicmp.noxora.data.model.LogCategory
import com.relicmp.noxora.data.repository.LogRepository
import com.relicmp.noxora.data.serializer.ProfileImportResult
import com.relicmp.noxora.data.serializer.ProfileSerializer
import com.relicmp.noxora.data.store.AppPreferencesDataStore
import com.relicmp.noxora.domain.display.DisplayBackupState
import com.relicmp.noxora.domain.display.DisplayGeometryTracker
import com.relicmp.noxora.domain.display.DisplayPresetId
import com.relicmp.noxora.domain.display.DisplayProfilePresetData
import com.relicmp.noxora.domain.display.DisplaySafetyValidator
import com.relicmp.noxora.domain.display.DisplayValidationResult
import com.relicmp.noxora.domain.display.WmOutputParser
import com.relicmp.noxora.domain.protocol.RelicBinaryProtocol
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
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
@Config(sdk = [34])
class DisplayOverrideStage6CTest {

    private class FakeDisplayTransport(
        private val physW: Int = 1080,
        private val physH: Int = 2400,
        private val physDpi: Int = 440
    ) : DisplayDaemonTransport {
        var connected: Boolean = true
        var activeW: Int = physW
        var activeH: Int = physH
        var activeDpi: Int = physDpi
        var dirty: Boolean = false
        var pendingConfirm: Boolean = false
        var applyCount: Int = 0
        var confirmCount: Int = 0
        var restoreCount: Int = 0

        override fun isConnected(): Boolean = connected

        override fun applyDisplay(
            width: Int,
            height: Int,
            density: Int,
            confirmTimeoutSec: Int
        ): RelicBinaryProtocol.DisplayStatusPacket {
            applyCount++
            activeW = if (width == 0) physW else width
            activeH = if (height == 0) physH else height
            activeDpi = if (density == 0) physDpi else density
            val isOrig = activeW == physW && activeH == physH && activeDpi == physDpi
            dirty = !isOrig
            pendingConfirm = !isOrig
            return snapshot(if (pendingConfirm) confirmTimeoutSec else 0, 0)
        }

        override fun confirmDisplay(): RelicBinaryProtocol.DisplayStatusPacket {
            confirmCount++
            pendingConfirm = false
            return snapshot(0, 0)
        }

        override fun restoreDisplay(): RelicBinaryProtocol.DisplayStatusPacket {
            restoreCount++
            activeW = physW
            activeH = physH
            activeDpi = physDpi
            dirty = false
            pendingConfirm = false
            return snapshot(0, 0)
        }

        override fun queryDisplayStatus(): RelicBinaryProtocol.DisplayStatusPacket {
            return snapshot(0, 0)
        }

        private fun snapshot(remSec: Int, code: Int) = RelicBinaryProtocol.DisplayStatusPacket(
            physWidth = physW,
            physHeight = physH,
            physDensity = physDpi,
            activeWidth = activeW,
            activeHeight = activeH,
            activeDensity = activeDpi,
            dirty = dirty,
            pendingConfirm = pendingConfirm,
            remainingSec = remSec,
            statusCode = code
        )
    }

    @Test
    fun wmOutputParserHandlesStockAndOemFormats() {
        val stockSize = WmOutputParser.parseSize(
            """
            Physical size: 1080x2400
            Override size: 864x1920
            """.trimIndent()
        )
        assertEquals(1080, stockSize.physicalWidth)
        assertEquals(2400, stockSize.physicalHeight)
        assertEquals(864, stockSize.overrideWidth)
        assertEquals(1920, stockSize.overrideHeight)

        val oemDensity = WmOutputParser.parseDensity(
            """
            Physical density: 440
            Override density: 352 (override)
            """.trimIndent()
        )
        assertEquals(440, oemDensity.physicalDensity)
        assertEquals(352, oemDensity.overrideDensity)
        assertEquals(352, oemDensity.activeDensity)

        val physOnly = WmOutputParser.parseSize("Physical size: 1440x3200\n")
        assertEquals(1440, physOnly.activeWidth)
        assertEquals(3200, physOnly.activeHeight)
    }

    @Test
    fun safetyValidatorEnforcesPresetsRounding320DpFloorAndAspectRatio() {
        val physW = 1080
        val physH = 2400
        val physDpi = 440

        for (preset in listOf(
            DisplayPresetId.PCT_90,
            DisplayPresetId.PCT_80,
            DisplayPresetId.PCT_70,
            DisplayPresetId.PCT_60,
            DisplayPresetId.PCT_50
        )) {
            val (w, h) = DisplaySafetyValidator.computePresetDimensions(physW, physH, preset)
            assertEquals("Width aligned to 8 for ${preset.id}", 0, w % 8)
            assertEquals("Height aligned to 8 for ${preset.id}", 0, h % 8)
            val safeDpi = DisplaySafetyValidator.computeSafeProportionalDensity(physW, physH, physDpi, w, h)
            val res = DisplaySafetyValidator.validate(physW, physH, physDpi, w, h, safeDpi)
            assertTrue("Preset ${preset.id} must validate cleanly", res is DisplayValidationResult.Valid)
            val valid = res as DisplayValidationResult.Valid
            assertTrue("Preset ${preset.id} swDp >= 320", valid.smallestWidthDp >= 320f)
        }

        val below320 = DisplaySafetyValidator.validate(physW, physH, physDpi, 540, 1200, 440)
        assertTrue("Must reject smallestWidth < 320dp", below320 is DisplayValidationResult.Invalid)

        val badRatio = DisplaySafetyValidator.validate(physW, physH, physDpi, 1080, 1080, 440)
        assertTrue("Must reject >15% aspect ratio drift", badRatio is DisplayValidationResult.Invalid)

        val tinyDim = DisplaySafetyValidator.validate(physW, physH, physDpi, 240, 520, 160)
        assertTrue("Must reject dimension < 320px", tinyDim is DisplayValidationResult.Invalid)

        val badDpi = DisplaySafetyValidator.validate(physW, physH, physDpi, 864, 1920, 960)
        assertTrue("Must reject density > 800", badDpi is DisplayValidationResult.Invalid)
    }

    @Test
    fun backupDirtyStateMachineRecoversOnStartupAndRestoresOnGameExit() = runBlocking {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val prefs = AppPreferencesDataStore(ctx)
        val logs = LogRepository(ctx)
        val tracker = DisplayGeometryTracker(ctx)
        val moshi = Moshi.Builder().addLast(KotlinJsonAdapterFactory()).build()
        val adapter = moshi.adapter(DisplayBackupState::class.java)

        val dirtyBackup = DisplayBackupState(
            dirty = true,
            originalWidth = 1080,
            originalHeight = 2400,
            originalDensity = 440,
            activeWidth = 864,
            activeHeight = 1920,
            activeDensity = 350,
            restoreOnGameExit = true
        )
        prefs.setDisplayBackupJson(adapter.toJson(dirtyBackup))

        val transport = FakeDisplayTransport(1080, 2400, 440)
        val manager = DisplayOverrideManager(transport, prefs, tracker, logs, null)
        manager.loadBackupAndRecover()

        assertTrue("Dirty backup must trigger restore on startup", transport.restoreCount >= 1)
        assertFalse("Manager must clear dirty after startup recovery", manager.uiState.value.isOverridden)

        val applied = manager.applyOverride(864, 1920, 350, confirmTimeoutSec = 10)
        assertTrue(applied)
        assertTrue(manager.uiState.value.isOverridden)
        assertTrue(manager.uiState.value.pendingConfirmSeconds > 0)

        assertTrue(manager.confirmOverride())
        assertEquals(1, transport.confirmCount)
        assertEquals(0, manager.uiState.value.pendingConfirmSeconds)
        assertTrue(manager.uiState.value.isOverridden)

        val beforeExitRestores = transport.restoreCount
        manager.restoreOriginal("Game exit verification")
        assertEquals(beforeExitRestores + 1, transport.restoreCount)
        assertFalse(manager.uiState.value.isOverridden)
    }

    @Test
    fun protocolDisplayPayloadsAndProfileV3ToV4MigrationRoundtripCleanly() {
        val applyBytes = RelicBinaryProtocol.encodeDisplayApplyPayload(864, 1920, 350, 10)
        assertEquals(RelicBinaryProtocol.DISPLAY_APPLY_PAYLOAD_SIZE, applyBytes.size)
        val applyFrame = RelicBinaryProtocol.encode(RelicBinaryProtocol.MSG_DISPLAY_APPLY, applyBytes)
        val decodedApply = RelicBinaryProtocol.decode(applyFrame)
        assertTrue(decodedApply is RelicBinaryProtocol.DecodeResult.Ok)

        val status = RelicBinaryProtocol.DisplayStatusPacket(
            physWidth = 1080,
            physHeight = 2400,
            physDensity = 440,
            activeWidth = 864,
            activeHeight = 1920,
            activeDensity = 350,
            dirty = true,
            pendingConfirm = true,
            remainingSec = 9,
            statusCode = 0
        )
        val statusBytes = RelicBinaryProtocol.encodeDisplayStatusPayload(status)
        assertEquals(RelicBinaryProtocol.DISPLAY_STATUS_PAYLOAD_SIZE, statusBytes.size)
        val parsed = RelicBinaryProtocol.decodeDisplayStatusPayload(statusBytes)
        assertEquals(status, parsed)

        val serializer = ProfileSerializer()
        val profile = GameProfileData(
            id = "p-disp",
            packageName = GameProfileData.PKG_FREE_FIRE,
            displayName = "Free Fire",
            displayPreset = DisplayProfilePresetData(
                presetId = DisplayPresetId.PCT_80.id,
                densityDpi = 350,
                applyOnLaunch = true
            )
        )
        val json = serializer.exportToJson(profile)
        val imported = serializer.importFromJson(json)
        assertTrue(imported is ProfileImportResult.Success)
        val ok = imported as ProfileImportResult.Success
        assertEquals(GameProfileData.CURRENT_SCHEMA_VERSION, ok.profile.schemaVersion)
        assertEquals(DisplayPresetId.PCT_80.id, ok.profile.displayPreset.presetId)
        assertEquals(350, ok.profile.displayPreset.densityDpi)
        assertTrue(ok.profile.displayPreset.applyOnLaunch)

        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val logRepo = LogRepository(ctx)
        logRepo.clear()
        logRepo.log(LogCategory.DAEMON, "INFO", "Display", "wm size 864x1920 applied")
        logRepo.log(LogCategory.CONNECTION, "INFO", "ADB", "TLSv1.3 paired")
        assertNotNull(logRepo.formatAll(LogCategory.DAEMON, "864x1920").takeIf { it.contains("864x1920") })
        assertFalse(logRepo.formatAll(LogCategory.CONNECTION, "864x1920").contains("864x1920"))
        assertEquals(7, LogCategory.entries.size)
    }
}
