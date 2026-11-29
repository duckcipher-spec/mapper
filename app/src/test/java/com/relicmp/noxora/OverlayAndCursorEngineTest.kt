package com.relicmp.noxora

import android.content.Context
import android.view.WindowManager
import androidx.test.core.app.ApplicationProvider
import com.relicmp.noxora.core.nativeengine.NativeEngineBridge
import com.relicmp.noxora.core.overlay.OverlayWindowController
import com.relicmp.noxora.data.model.GameProfileData
import com.relicmp.noxora.domain.cursor.CursorScaleCalculator
import com.relicmp.noxora.domain.protocol.RelicBinaryProtocol
import com.relicmp.noxora.domain.session.ForegroundSessionCoordinator
import com.relicmp.noxora.domain.session.ForegroundSessionState
import com.relicmp.noxora.domain.session.SessionAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = RelicApplication::class)
class OverlayAndCursorEngineTest {

    @Test
    fun cursorScaleCalculatorMatchesTrueHardwareDpiWithoutAcceleration() {
        val dpis = intArrayOf(320, 420, 560)
        val cpis = intArrayOf(400, 800, 1600, 3200)
        val speeds = floatArrayOf(0.5f, 1.0f, 2.0f)

        for (dpi in dpis) {
            for (cpi in cpis) {
                for (speed in speeds) {
                    val expectedScale = (dpi.toFloat() / cpi.toFloat()) * speed
                    assertEquals(expectedScale, CursorScaleCalculator.pixelsPerCount(dpi, cpi, speed), 1e-4f)
                    val inchTravel = CursorScaleCalculator.physicalInchTravelPx(dpi, cpi, speed)
                    assertEquals(dpi.toFloat() * speed, inchTravel, 1e-2f)
                }
            }
        }

        val small = CursorScaleCalculator.deltaCountsToPixels(10, 420, 800, 1.0f)
        val large = CursorScaleCalculator.deltaCountsToPixels(100, 420, 800, 1.0f)
        assertEquals(small * 10f, large, 1e-3f)
    }

    @Test
    fun foregroundSessionCoordinatorStartsStopsAndIgnoresSystemUiAndIme() {
        val coordinator = ForegroundSessionCoordinator("com.relicmp.noxora")
        val configured = setOf(GameProfileData.PKG_FREE_FIRE, "com.example.customfps")

        assertTrue(coordinator.state.value is ForegroundSessionState.Idle)

        assertEquals(
            SessionAction.START_GAME_SESSION,
            coordinator.onForegroundPackageChanged(GameProfileData.PKG_FREE_FIRE, configured)
        )
        val activeState = coordinator.state.value
        assertTrue(activeState is ForegroundSessionState.Active)
        assertEquals(GameProfileData.PKG_FREE_FIRE, (activeState as ForegroundSessionState.Active).packageName)
        assertTrue(activeState.overlayPending)

        coordinator.markOverlayAttached()
        assertFalse((coordinator.state.value as ForegroundSessionState.Active).overlayPending)

        assertEquals(
            SessionAction.NONE,
            coordinator.onForegroundPackageChanged("com.android.systemui", configured)
        )
        assertTrue(coordinator.state.value is ForegroundSessionState.Active)

        assertEquals(
            SessionAction.NONE,
            coordinator.onForegroundPackageChanged("com.google.android.inputmethod.latin", configured)
        )
        assertTrue(coordinator.state.value is ForegroundSessionState.Active)

        assertEquals(
            SessionAction.NONE,
            coordinator.onForegroundPackageChanged("com.relicmp.noxora", configured)
        )
        assertTrue(coordinator.state.value is ForegroundSessionState.Active)

        assertEquals(
            SessionAction.STOP_GAME_SESSION,
            coordinator.onForegroundPackageChanged("com.android.launcher3", configured)
        )
        assertTrue(coordinator.state.value is ForegroundSessionState.Idle)

        assertEquals(
            SessionAction.START_GAME_SESSION,
            coordinator.onForegroundPackageChanged(GameProfileData.PKG_FREE_FIRE_MAX, configured)
        )
        assertEquals(
            GameProfileData.PKG_FREE_FIRE_MAX,
            (coordinator.state.value as ForegroundSessionState.Active).packageName
        )
    }

    @Test
    fun overlayWindowFlagsNeverBlockStatusBarOrSystemTouches() {
        val cursorFlags = OverlayWindowController.cursorWindowFlags()
        assertNotEquals(0, cursorFlags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE)
        assertNotEquals(0, cursorFlags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)
        assertNotEquals(0, cursorFlags and WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN)

        val handleFlags = OverlayWindowController.handleWindowFlags()
        assertNotEquals(0, handleFlags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)
        assertNotEquals(0, handleFlags and WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL)

        val defaultPanelFlags = OverlayWindowController.panelWindowFlags(focusable = false)
        assertNotEquals(0, defaultPanelFlags and WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL)
        assertNotEquals(0, defaultPanelFlags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)
        assertNotEquals(0, defaultPanelFlags and WindowManager.LayoutParams.FLAG_BLUR_BEHIND)

        val capturePanelFlags = OverlayWindowController.panelWindowFlags(focusable = true)
        assertNotEquals(0, capturePanelFlags and WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL)
        assertEquals(0, capturePanelFlags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)
    }

    @Test
    fun nativeEngineBridgeModeTransitionsAndZeroAllocCursorRead() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val logRepo = RelicApplication.from(ctx).container.logRepository
        val bridge = NativeEngineBridge(logRepo)
        bridge.initialize(width = 2400, height = 1080, dpi = 420, cpi = 800)

        val buf = FloatArray(4)
        assertTrue(bridge.readCursorInto(buf))
        assertEquals(1200f, buf[0], 1e-2f)
        assertEquals(540f, buf[1], 1e-2f)
        assertEquals(1f, buf[2], 1e-3f)
        assertEquals(RelicBinaryProtocol.MODE_UI.toFloat(), buf[3], 1e-3f)

        val expectedDx = CursorScaleCalculator.deltaCountsToPixels(80, 420, 800, 1.0f)
        val expectedDy = CursorScaleCalculator.deltaCountsToPixels(-40, 420, 800, 1.0f)
        bridge.dispatchRawDelta(80, -40, 800)

        assertTrue(bridge.readCursorInto(buf))
        assertEquals(1200f + expectedDx, buf[0], 1e-2f)
        assertEquals(540f + expectedDy, buf[1], 1e-2f)

        bridge.setMode(RelicBinaryProtocol.MODE_GAME)
        assertTrue(bridge.readCursorInto(buf))
        assertEquals(0f, buf[2], 1e-3f)
        assertEquals(RelicBinaryProtocol.MODE_GAME.toFloat(), buf[3], 1e-3f)
        assertEquals(1200f + expectedDx, buf[0], 1e-2f)
        assertEquals(540f + expectedDy, buf[1], 1e-2f)

        bridge.setMode(RelicBinaryProtocol.MODE_UI)
        assertTrue(bridge.readCursorInto(buf))
        assertEquals(1f, buf[2], 1e-3f)
        assertEquals(RelicBinaryProtocol.MODE_UI.toFloat(), buf[3], 1e-3f)

        val grabEnablePayload = RelicBinaryProtocol.encodeModePayload(
            RelicBinaryProtocol.MODE_UI,
            RelicBinaryProtocol.MODE_FLAG_GRAB_ENABLE
        )
        assertEquals(8, grabEnablePayload.size)
        val modeBuf = java.nio.ByteBuffer.wrap(grabEnablePayload).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        assertEquals(RelicBinaryProtocol.MODE_UI, modeBuf.int)
        assertEquals(RelicBinaryProtocol.MODE_FLAG_GRAB_ENABLE, modeBuf.int)

        bridge.shutdown()
    }
}
