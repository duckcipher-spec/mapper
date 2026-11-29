package com.relicmp.noxora.core.nativeengine

import com.relicmp.noxora.data.model.GameProfileData
import com.relicmp.noxora.data.model.LogCategory
import com.relicmp.noxora.data.model.MappingNodeType
import com.relicmp.noxora.data.repository.LogRepository
import com.relicmp.noxora.domain.cursor.CursorScaleCalculator
import com.relicmp.noxora.domain.display.DisplayGeometry
import com.relicmp.noxora.domain.filter.LeapfrogViewSimulator
import com.relicmp.noxora.domain.protocol.RelicBinaryProtocol
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.max

data class EngineTelemetry(
    val nativeLoaded: Boolean = false,
    val protocolVersion: Int = RelicBinaryProtocol.VERSION.toInt(),
    val cursorX: Float = 960f,
    val cursorY: Float = 540f,
    val mode: Int = RelicBinaryProtocol.MODE_UI,
    val cursorVisible: Boolean = true,
    val inputLatencyUs: Long = 0L,
    val frameTimeUs: Long = 0L,
    val eventsPerSec: Int = 0,
    val ringLatencyUs: Int = 0,
    val processedEvents: Long = 0L,
    val sharedRingsAttached: Boolean = false
)

class NativeEngineBridge(private val logRepository: LogRepository) {

    private var nativeAvailable = false
    private var sharedRingsAttached = false
    private var screenW = 2400
    private var screenH = 1080
    private var displayDpi = 420
    private var mouseCpi = 800
    private var cursorSpeed = 1.0f
    private var fallbackCursorX = 1200f
    private var fallbackCursorY = 540f
    private var fallbackMode = RelicBinaryProtocol.MODE_UI
    private var fallbackCursorVisible = true
    private var fallbackView = LeapfrogViewSimulator()
    private var fallbackSensX = 4.5f
    private var fallbackSensY = 4.0f
    private var fallbackAccel = 0.25f

    private val _telemetry = MutableStateFlow(EngineTelemetry())
    val telemetry: StateFlow<EngineTelemetry> = _telemetry.asStateFlow()

    init {
        nativeAvailable = runCatching {
            System.loadLibrary("relic_engine")
            true
        }.getOrDefault(false)
    }

    fun initialize(width: Int, height: Int, dpi: Int, cpi: Int = 800) {
        screenW = max(320, width)
        screenH = max(240, height)
        displayDpi = dpi.coerceIn(120, 800)
        mouseCpi = cpi.coerceIn(200, 16000)
        fallbackCursorX = screenW * 0.5f
        fallbackCursorY = screenH * 0.5f
        fallbackView = LeapfrogViewSimulator(screenW, screenH)
        if (nativeAvailable) {
            runCatching {
                nativeInit(screenW, screenH, displayDpi, mouseCpi, logRepository.crashLogPath())
            }.onFailure {
                nativeAvailable = false
                logRepository.log(LogCategory.CRASH, "WARN", "NativeBridge", "JNI init fallback: ${it.message}")
            }
        }
        val proto = if (nativeAvailable) runCatching { nativeProtocolVersion() }.getOrDefault(1) else 1
        _telemetry.value = EngineTelemetry(
            nativeLoaded = nativeAvailable,
            protocolVersion = proto,
            cursorX = fallbackCursorX,
            cursorY = fallbackCursorY,
            mode = fallbackMode,
            cursorVisible = fallbackCursorVisible,
            sharedRingsAttached = sharedRingsAttached
        )
        logRepository.log(
            LogCategory.INPUT,
            "INFO",
            "NativeBridge",
            "Engine siap (${screenW}x${screenH}, native=$nativeAvailable, proto=v$proto)"
        )
    }

    fun updateDisplayGeometry(geometry: DisplayGeometry) {
        val prevW = screenW.coerceAtLeast(1)
        val prevH = screenH.coerceAtLeast(1)
        val xNorm = (fallbackCursorX / prevW).coerceIn(0f, 1f)
        val yNorm = (fallbackCursorY / prevH).coerceIn(0f, 1f)
        screenW = geometry.safeWidthPx
        screenH = geometry.safeHeightPx
        displayDpi = geometry.safeDensityDpi
        fallbackCursorX = (xNorm * screenW).coerceIn(0f, (screenW - 1).toFloat())
        fallbackCursorY = (yNorm * screenH).coerceIn(0f, (screenH - 1).toFloat())
        fallbackView.updateDisplayGeometry(screenW, screenH)
        if (nativeAvailable) {
            runCatching {
                nativeUpdateDisplayGeometry(screenW, screenH, displayDpi, System.nanoTime())
            }
        }
        _telemetry.value = _telemetry.value.copy(
            cursorX = fallbackCursorX,
            cursorY = fallbackCursorY
        )
        logRepository.log(
            LogCategory.VIEW,
            "INFO",
            "DisplayGeometry",
            "Geometri dinamis diperbarui: ${screenW}x${screenH} @ ${displayDpi}dpi (sw=${geometry.smallestWidthDp.toInt()}dp)"
        )
    }

    fun attachSharedRings(inboundFd: Int, outboundFd: Int): Boolean {
        if (!nativeAvailable || inboundFd < 0 || outboundFd < 0) {
            return false
        }
        val ok = runCatching { nativeAttachSharedRings(inboundFd, outboundFd) }.getOrDefault(false)
        sharedRingsAttached = ok
        _telemetry.value = _telemetry.value.copy(sharedRingsAttached = ok)
        logRepository.log(
            LogCategory.INPUT,
            if (ok) "INFO" else "WARN",
            "NativeBridge",
            if (ok) "Shared memory ring buffer terpasang ke engine C++" else "Gagal memasang shared memory ring buffer"
        )
        return ok
    }

    fun detachSharedRings() {
        if (nativeAvailable && sharedRingsAttached) {
            runCatching { nativeDetachSharedRings() }
        }
        sharedRingsAttached = false
        _telemetry.value = _telemetry.value.copy(sharedRingsAttached = false)
    }

    fun injectTestTap(xAbs: Int, yAbs: Int): Boolean {
        if (!nativeAvailable || !sharedRingsAttached) {
            return false
        }
        return runCatching { nativeInjectTestTap(xAbs, yAbs) }.getOrDefault(false)
    }

    fun pollTelemetry() {
        if (nativeAvailable) {
            refreshTelemetry()
        }
    }

    fun applyProfile(profile: GameProfileData, cursorSpeedMultiplier: Float) {
        cursorSpeed = cursorSpeedMultiplier.coerceIn(0.1f, 5.0f)
        val vc = profile.viewConfig
        fallbackSensX = vc.sensitivityX
        fallbackSensY = vc.sensitivityY
        fallbackAccel = vc.acceleration

        val viewNode = profile.nodes.firstOrNull { it.type == MappingNodeType.VIEW }
        val anchorX = viewNode?.xNorm ?: 0.68f
        val anchorY = viewNode?.yNorm ?: 0.50f
        fallbackView.configure(vc, anchorX, anchorY)

        val joyNode = profile.nodes.firstOrNull { it.type == MappingNodeType.JOYSTICK }
        if (nativeAvailable) {
            nativeSetCursorSpeed(cursorSpeed)
            setAdvancedModifiers(
                vc.adsKeyCode,
                vc.adsSensitivityMultiplier,
                vc.yDragBoost,
                joyNode?.silentWalkKeyCode ?: 29,
                joyNode?.silentWalkRadiusRatio ?: 0.48f
            )
            nativeConfigureView(
                vc.sensitivityX,
                vc.sensitivityY,
                vc.acceleration,
                vc.antiJitterMinCutoff,
                vc.antiJitterBeta,
                vc.aimAssistStrength,
                vc.aimPcEnabled,
                vc.antiStutterEnabled,
                anchorX,
                anchorY,
                vc.joystickExclusionX,
                vc.editGHiddenOffset,
                vc.editGKeyCode
            )
            syncMappingTable(profile)
        }
        logRepository.log(
            LogCategory.VIEW,
            "INFO",
            "NativeBridge",
            "Profil diterapkan (diff-sync): ${profile.nodes.size} node, sens=${vc.sensitivityX}/${vc.sensitivityY}, aimPC=${vc.aimPcEnabled}"
        )
    }

    fun syncMappingTable(profile: GameProfileData) {
        if (!nativeAvailable) return
        val nodes = profile.nodes.take(32)
        val n = nodes.size
        val kinds = IntArray(n)
        val keyCodes = IntArray(n)
        val keyUps = IntArray(n)
        val keyDowns = IntArray(n)
        val keyLefts = IntArray(n)
        val keyRights = IntArray(n)
        val xNorms = FloatArray(n)
        val yNorms = FloatArray(n)
        val radiusNorms = FloatArray(n)
        val macroIntervals = IntArray(n)
        val slots = IntArray(n)
        val macroChannels = IntArray(n)
        var macroIdx = 0
        for (i in 0 until n) {
            val node = nodes[i]
            kinds[i] = when (node.type) {
                MappingNodeType.CLICK -> 1
                MappingNodeType.MACRO -> 2
                MappingNodeType.JOYSTICK -> 3
                MappingNodeType.TYPING_MODE -> 4
                MappingNodeType.VIEW -> 5
                MappingNodeType.SWIPE, MappingNodeType.RADIAL_MENU -> 1
            }
            keyCodes[i] = node.keyCode
            keyUps[i] = node.keyUp
            keyDowns[i] = node.keyDown
            keyLefts[i] = node.keyLeft
            keyRights[i] = node.keyRight
            xNorms[i] = node.xNorm
            yNorms[i] = node.yNorm
            radiusNorms[i] = (node.sizeDp / 640f).coerceIn(0.04f, 0.25f)
            macroIntervals[i] = node.macroIntervalMs
            slots[i] = node.slotId
            macroChannels[i] = if (node.type == MappingNodeType.MACRO) macroIdx++ else 0
        }
        runCatching {
            nativeSyncMappingTable(
                kinds,
                keyCodes,
                keyUps,
                keyDowns,
                keyLefts,
                keyRights,
                xNorms,
                yNorms,
                radiusNorms,
                macroIntervals,
                slots,
                macroChannels,
                n,
                System.nanoTime()
            )
        }
    }

    fun setKeyCaptureEnabled(enabled: Boolean) {
        if (nativeAvailable) {
            runCatching { nativeSetKeyCaptureEnabled(enabled) }
        }
    }

    fun consumeCapturedKey(): Int {
        if (!nativeAvailable) return 0
        return runCatching { nativeConsumeCapturedKey() }.getOrDefault(0)
    }

    fun updateOverlayRect(left: Float, top: Float, right: Float, bottom: Float, visible: Boolean) {
        if (nativeAvailable) {
            nativeSetOverlayRect(left, top, right, bottom, visible)
        }
    }

    fun updateHandleRect(left: Float, top: Float, right: Float, bottom: Float, visible: Boolean) {
        if (nativeAvailable) {
            nativeSetHandleRect(left, top, right, bottom, visible)
        }
    }

    fun setMode(mode: Int) {
        val nowNs = System.nanoTime()
        if (nativeAvailable) {
            nativeSetMode(mode, nowNs)
            refreshTelemetry()
        } else {
            fallbackMode = mode
            fallbackCursorVisible = (mode == RelicBinaryProtocol.MODE_UI)
            _telemetry.value = _telemetry.value.copy(
                mode = fallbackMode,
                cursorVisible = fallbackCursorVisible
            )
        }
    }

    fun setAdvancedModifiers(adsKey: Int, adsMult: Float, yBoost: Float, walkKey: Int, walkRatio: Float) {
        if (nativeAvailable) {
            runCatching { nativeSetAdvancedModifiers(adsKey, adsMult, yBoost, walkKey, walkRatio) }
        }
    }

    fun injectTouchAction(slot: Int, action: Int, trackingId: Int, xAbs: Int, yAbs: Int) {
        if (nativeAvailable) {
            runCatching { nativeInjectTouchAction(slot, action, trackingId, xAbs, yAbs) }
        }
    }

    fun isDaemonRingsAttached(): Boolean = sharedRingsAttached

    fun readCursorInto(out: FloatArray): Boolean {
        if (out.size < 4) return false
        if (nativeAvailable) {
            val ok = runCatching { nativeReadCursorInto(out) }.getOrDefault(false)
            if (ok) return true
        }
        out[0] = fallbackCursorX
        out[1] = fallbackCursorY
        out[2] = if (fallbackCursorVisible) 1f else 0f
        out[3] = fallbackMode.toFloat()
        return true
    }

    fun toggleEditG() {
        val nowNs = System.nanoTime()
        if (nativeAvailable) {
            nativeToggleEditG(nowNs)
            refreshTelemetry()
        } else {
            fallbackCursorVisible = !fallbackCursorVisible
            fallbackMode = if (fallbackCursorVisible) {
                RelicBinaryProtocol.MODE_UI
            } else {
                RelicBinaryProtocol.MODE_GAME
            }
            _telemetry.value = _telemetry.value.copy(
                mode = fallbackMode,
                cursorVisible = fallbackCursorVisible
            )
        }
        logRepository.log(
            LogCategory.VIEW,
            "INFO",
            "EditG",
            "Mode=${if (_telemetry.value.mode == RelicBinaryProtocol.MODE_GAME) "GAME+AimPC" else "UI"}"
        )
    }

    fun dispatchRawDelta(dx: Int, dy: Int, cpi: Int = mouseCpi) {
        val startNs = System.nanoTime()
        if (nativeAvailable) {
            if (dx != 0) nativeProcessRawEvent(startNs, 2, 0, dx, cpi)
            if (dy != 0) nativeProcessRawEvent(startNs, 2, 1, dy, cpi)
            refreshTelemetry()
        } else {
            val scale = CursorScaleCalculator.pixelsPerCount(displayDpi, cpi, cursorSpeed)
            if (fallbackMode == RelicBinaryProtocol.MODE_UI) {
                fallbackCursorX = (fallbackCursorX + dx * scale).coerceIn(0f, (screenW - 1).toFloat())
                fallbackCursorY = (fallbackCursorY + dy * scale).coerceIn(0f, (screenH - 1).toFloat())
            } else {
                fallbackView.step(dx.toFloat(), dy.toFloat(), 0.008f, fallbackSensX, fallbackSensY, fallbackAccel)
            }
            val elapsedUs = (System.nanoTime() - startNs) / 1000L
            _telemetry.value = _telemetry.value.copy(
                cursorX = fallbackCursorX,
                cursorY = fallbackCursorY,
                mode = fallbackMode,
                cursorVisible = fallbackCursorVisible,
                inputLatencyUs = elapsedUs
            )
        }
    }

    fun updateFrameTimeUs(frameUs: Long) {
        _telemetry.value = _telemetry.value.copy(frameTimeUs = frameUs)
    }

    fun shutdown() {
        detachSharedRings()
        if (nativeAvailable) {
            runCatching { nativeShutdown() }
        }
    }

    private fun refreshTelemetry() {
        val arr = runCatching { nativeSnapshotTelemetry() }.getOrNull() ?: return
        if (arr.size >= 8) {
            _telemetry.value = _telemetry.value.copy(
                cursorX = arr[0],
                cursorY = arr[1],
                mode = arr[2].toInt(),
                cursorVisible = arr[3] > 0.5f,
                inputLatencyUs = arr[4].toLong(),
                eventsPerSec = arr[5].toInt(),
                ringLatencyUs = arr[6].toInt(),
                processedEvents = arr[7].toLong(),
                sharedRingsAttached = sharedRingsAttached
            )
        } else if (arr.size >= 5) {
            _telemetry.value = _telemetry.value.copy(
                cursorX = arr[0],
                cursorY = arr[1],
                mode = arr[2].toInt(),
                cursorVisible = arr[3] > 0.5f,
                inputLatencyUs = arr[4].toLong(),
                sharedRingsAttached = sharedRingsAttached
            )
        }
    }

    private external fun nativeInit(width: Int, height: Int, displayDpi: Int, mouseCpi: Int, crashLogPath: String): Boolean
    private external fun nativeShutdown()
    private external fun nativeAttachSharedRings(inboundFd: Int, outboundFd: Int): Boolean
    private external fun nativeDetachSharedRings()
    private external fun nativeInjectTestTap(xAbs: Int, yAbs: Int): Boolean
    private external fun nativeUpdateDisplayGeometry(width: Int, height: Int, displayDpi: Int, timestampNs: Long)
    private external fun nativeConfigureView(
        sensX: Float,
        sensY: Float,
        accel: Float,
        minCutoff: Float,
        beta: Float,
        aimAssist: Float,
        aimPc: Boolean,
        antiStutter: Boolean,
        anchorX: Float,
        anchorY: Float,
        exclusionX: Float,
        editGOffset: Float,
        editGKey: Int
    )
    private external fun nativeSetCursorSpeed(multiplier: Float)
    private external fun nativeSetOverlayRect(left: Float, top: Float, right: Float, bottom: Float, visible: Boolean)
    private external fun nativeSetHandleRect(left: Float, top: Float, right: Float, bottom: Float, visible: Boolean)
    private external fun nativeSetMode(mode: Int, timestampNs: Long)
    private external fun nativeReadCursorInto(out: FloatArray): Boolean
    private external fun nativeClearNodes()
    private external fun nativeAddNode(
        kind: Int,
        keyCode: Int,
        keyUp: Int,
        keyDown: Int,
        keyLeft: Int,
        keyRight: Int,
        xNorm: Float,
        yNorm: Float,
        radiusNorm: Float,
        macroIntervalMs: Int,
        slot: Int,
        macroChannel: Int
    ): Boolean
    private external fun nativeSyncMappingTable(
        kinds: IntArray,
        keyCodes: IntArray,
        keyUps: IntArray,
        keyDowns: IntArray,
        keyLefts: IntArray,
        keyRights: IntArray,
        xNorms: FloatArray,
        yNorms: FloatArray,
        radiusNorms: FloatArray,
        macroIntervals: IntArray,
        slots: IntArray,
        macroChannels: IntArray,
        count: Int,
        timestampNs: Long
    ): Boolean
    private external fun nativeSetKeyCaptureEnabled(enabled: Boolean)
    private external fun nativeConsumeCapturedKey(): Int
    private external fun nativeProcessRawEvent(timestampNs: Long, evType: Int, code: Int, value: Int, deviceCpi: Int)
    private external fun nativeToggleEditG(timestampNs: Long)
    private external fun nativeSnapshotTelemetry(): FloatArray
    private external fun nativeProtocolVersion(): Int
    private external fun nativeSetAdvancedModifiers(adsKey: Int, adsMult: Float, yBoost: Float, walkKey: Int, walkRatio: Float)
    private external fun nativeInjectTouchAction(slot: Int, action: Int, trackingId: Int, xAbs: Int, yAbs: Int)
}
