package com.relicmp.noxora

import android.content.Context
import android.graphics.Color
import android.view.View
import android.view.WindowManager
import androidx.test.core.app.ApplicationProvider
import com.relicmp.noxora.core.overlay.OverlayWindowController
import com.relicmp.noxora.data.model.GameProfileData
import com.relicmp.noxora.data.model.ProfileExportEnvelope
import com.relicmp.noxora.data.model.VisualFilterConfigData
import com.relicmp.noxora.data.serializer.ProfileImportResult
import com.relicmp.noxora.data.serializer.ProfileSerializer
import com.relicmp.noxora.domain.filter.RainAdaptiveController
import com.relicmp.noxora.domain.filter.VisualFilterEffect
import com.relicmp.noxora.domain.filter.VisualFilterPresetRegistry
import com.relicmp.noxora.ui.components.VisualFilterOverlayView
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = RelicApplication::class)
class VisualFilterStage5BTest {

    @Test
    fun presetRegistryProvidesFiveDataDrivenPresetsWithoutHdAndInterpolatesIntensity() {
        val ids = VisualFilterPresetRegistry.presets.map { it.id }
        assertEquals(
            listOf("none", "bright", "dark", "sunset", "rain"),
            ids
        )
        assertFalse(ids.any { it.equals("hd", ignoreCase = true) })

        val disabledEval = VisualFilterPresetRegistry.evaluate("sunset", 80, enabled = false)
        assertFalse(disabledEval.active)
        assertEquals(Color.TRANSPARENT, disabledEval.topArgb)

        val zeroEval = VisualFilterPresetRegistry.evaluate("dark", 0, enabled = true)
        assertFalse(zeroEval.active)

        val halfDark = VisualFilterPresetRegistry.evaluate("dark", 50, enabled = true)
        val fullDark = VisualFilterPresetRegistry.evaluate("dark", 100, enabled = true)
        assertTrue(halfDark.active)
        assertTrue(fullDark.active)
        assertTrue(halfDark.hasVignette)
        assertTrue(Color.alpha(fullDark.topArgb) > Color.alpha(halfDark.topArgb))
        assertTrue(Color.alpha(fullDark.vignetteEdgeArgb) > Color.alpha(halfDark.vignetteEdgeArgb))

        val rainEval = VisualFilterPresetRegistry.evaluate("rain", 70, enabled = true)
        assertTrue(rainEval.active)
        assertEquals(VisualFilterEffect.RAIN, rainEval.effect)
    }

    @Test
    fun rainAdaptiveControllerCapsFpsThrottlesSlowFramesAndRespectsBatterySaverAndAnimations() {
        assertEquals(33_333_333L, RainAdaptiveController.MIN_FRAME_INTERVAL_NS)
        val ctrl = RainAdaptiveController(maxDrops = 72, minDrops = 12)

        assertTrue(ctrl.shouldRenderRain(rainEffectActive = true, batterySaverEnabled = false, animationsDisabled = false, nowMs = 1000L))
        assertFalse(ctrl.shouldRenderRain(rainEffectActive = true, batterySaverEnabled = true, animationsDisabled = false, nowMs = 1000L))
        assertFalse(ctrl.shouldRenderRain(rainEffectActive = true, batterySaverEnabled = false, animationsDisabled = true, nowMs = 1000L))
        assertFalse(ctrl.shouldRenderRain(rainEffectActive = false, batterySaverEnabled = false, animationsDisabled = false, nowMs = 1000L))

        val fullDrops = ctrl.targetDropCount(1.0f)
        val halfDrops = ctrl.targetDropCount(0.5f)
        assertTrue(fullDrops > halfDrops)

        ctrl.onFrameSample(28f, nowMs = 1100L)
        val reducedDrops = ctrl.targetDropCount(1.0f)
        assertTrue(reducedDrops < fullDrops)

        ctrl.onFrameSample(45f, nowMs = 1200L)
        ctrl.onFrameSample(45f, nowMs = 1250L)
        ctrl.onFrameSample(45f, nowMs = 1300L)
        ctrl.onFrameSample(45f, nowMs = 1350L)
        assertTrue(ctrl.isPaused(nowMs = 1400L))
        assertFalse(ctrl.shouldRenderRain(rainEffectActive = true, batterySaverEnabled = false, animationsDisabled = false, nowMs = 1400L))
        assertTrue(ctrl.shouldRenderRain(rainEffectActive = true, batterySaverEnabled = false, animationsDisabled = false, nowMs = 5000L))
    }

    @Test
    fun profileSerializerPersistsVisualFilterPerProfileAndMigratesLegacyV2Safely() {
        val serializer = ProfileSerializer()
        val profile = GameProfileData(
            id = "ff-filter-1",
            packageName = GameProfileData.PKG_FREE_FIRE,
            displayName = "Free Fire",
            visualFilter = VisualFilterConfigData(
                enabled = true,
                presetId = VisualFilterPresetRegistry.ID_SUNSET,
                intensity = 75
            )
        )
        val exported = serializer.exportToJson(profile, exportedAtMs = 1710000000000L)
        val roundtrip = serializer.importFromJson(exported)
        assertTrue(roundtrip is ProfileImportResult.Success)
        val okRoundtrip = roundtrip as ProfileImportResult.Success
        assertEquals(profile.visualFilter, okRoundtrip.profile.visualFilter)

        val legacyV2ProfileJson = """{"schemaVersion":2,"id":"legacy-v2","packageName":"com.dts.freefireth","displayName":"Free Fire","nodes":[],"viewConfig":{"sensitivityX":1.0,"sensitivityY":1.0,"yRatio":1.0,"aimAssistStrength":0.0,"smoothingEnabled":true,"aimPcAutoOnCursorHide":true,"editGKeyCode":34,"resetCenterKeyCode":41},"updatedAtMs":1700000000000}"""
        val moshi = Moshi.Builder().addLast(KotlinJsonAdapterFactory()).build()
        val profileAdapter = moshi.adapter(GameProfileData::class.java)
        val envelopeAdapter = moshi.adapter(ProfileExportEnvelope::class.java)
        val parsedLegacy = profileAdapter.fromJson(legacyV2ProfileJson)
        assertTrue(parsedLegacy != null)
        val normalizedProfileJson = profileAdapter.toJson(parsedLegacy)
        val v2EnvelopeJson = envelopeAdapter.toJson(
            ProfileExportEnvelope(
                schemaVersion = 2,
                exportedAtMs = 1700000000000L,
                profile = parsedLegacy ?: profile,
                sha256Checksum = serializer.sha256Hex(normalizedProfileJson)
            )
        )
        val migrated = serializer.importFromJson(v2EnvelopeJson)
        assertTrue(migrated is ProfileImportResult.Success)
        val okMigrated = migrated as ProfileImportResult.Success
        assertEquals(2, okMigrated.migratedFromVersion)
        assertEquals(GameProfileData.CURRENT_SCHEMA_VERSION, okMigrated.profile.schemaVersion)
        assertFalse(okMigrated.profile.visualFilter.enabled)
        assertEquals("none", okMigrated.profile.visualFilter.presetId)
        assertEquals(60, okMigrated.profile.visualFilter.intensity)
    }

    @Test
    fun migratesInvalidPresetAndOutOfRangeIntensityToSafeDefaults() {
        val serializer = ProfileSerializer()
        val moshi = Moshi.Builder().addLast(KotlinJsonAdapterFactory()).build()
        val profileAdapter = moshi.adapter(GameProfileData::class.java)
        val envelopeAdapter = moshi.adapter(ProfileExportEnvelope::class.java)

        val badProfile = GameProfileData(
            schemaVersion = 2,
            id = "bad-filter",
            packageName = GameProfileData.PKG_FREE_FIRE,
            displayName = "Free Fire",
            visualFilter = VisualFilterConfigData(
                enabled = true,
                presetId = "hd_fake",
                intensity = 240
            )
        )
        val checksum = serializer.sha256Hex(profileAdapter.toJson(badProfile))
        val raw = envelopeAdapter.toJson(
            ProfileExportEnvelope(
                schemaVersion = 2,
                exportedAtMs = 1700000000000L,
                profile = badProfile,
                sha256Checksum = checksum
            )
        )
        val imported = serializer.importFromJson(raw) as ProfileImportResult.Success
        assertEquals("none", imported.profile.visualFilter.presetId)
        assertEquals(100, imported.profile.visualFilter.intensity)
    }

    @Test
    fun filterWindowFlagsAreNonTouchableAndStrictZOrderKeepsFilterBelowCursorAndMenu() {
        val flags = OverlayWindowController.filterWindowFlags()
        assertTrue((flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE) != 0)
        assertTrue((flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE) != 0)
        assertTrue((flags and WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN) != 0)
        assertTrue((flags and WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS) != 0)

        val layers = OverlayWindowController.Z_ORDER_LAYERS
        assertEquals(0, layers.indexOf("FILTER"))
        assertTrue(layers.indexOf("FILTER") < layers.indexOf("HANDLE"))
        assertTrue(layers.indexOf("FILTER") < layers.indexOf("PANEL"))
        assertTrue(layers.indexOf("FILTER") < layers.indexOf("CURSOR"))
        assertEquals(layers.lastIndex, layers.indexOf("CURSOR"))

        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val view = VisualFilterOverlayView(ctx)
        assertEquals(View.LAYER_TYPE_HARDWARE, view.layerType)
        view.applyConfig(VisualFilterConfigData(enabled = false, presetId = "sunset", intensity = 60), animateTransition = false)
        assertEquals(View.GONE, view.visibility)

        view.applyConfig(VisualFilterConfigData(enabled = true, presetId = "sunset", intensity = 70), animateTransition = false)
        assertEquals(View.VISIBLE, view.visibility)

        view.setBatterySaver(true)
        view.applyConfig(VisualFilterConfigData(enabled = true, presetId = "rain", intensity = 80), animateTransition = false)
        assertEquals(View.VISIBLE, view.visibility)
        view.stopAnimations()
    }
}
