package com.relicmp.noxora.core.overlay

import android.content.Context
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextWatcher
import android.view.ContextThemeWrapper
import android.view.GestureDetector
import android.view.Gravity
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.google.android.material.switchmaterial.SwitchMaterial
import com.relicmp.noxora.R
import com.relicmp.noxora.core.nativeengine.NativeEngineBridge
import com.relicmp.noxora.data.model.GameProfileData
import com.relicmp.noxora.data.model.LogCategory
import com.relicmp.noxora.data.model.MappingNodeData
import com.relicmp.noxora.data.model.MappingNodeType
import com.relicmp.noxora.data.model.OverlayCursorConfig
import com.relicmp.noxora.data.model.VisualFilterConfigData
import com.relicmp.noxora.data.repository.LogRepository
import com.relicmp.noxora.data.repository.ProfileRepository
import com.relicmp.noxora.domain.filter.VisualFilterPresetRegistry
import com.relicmp.noxora.domain.validator.JoystickDirection
import com.relicmp.noxora.domain.validator.KeyCodeFormatter
import com.relicmp.noxora.data.model.ViewConfigData
import com.relicmp.noxora.domain.display.DisplayGeometry
import com.relicmp.noxora.domain.validator.MappingValidator
import com.relicmp.noxora.domain.validator.ValidationResult
import com.relicmp.noxora.ui.components.CursorOverlayView
import com.relicmp.noxora.ui.components.MotionSpring
import com.relicmp.noxora.ui.components.VisualFilterOverlayView
import java.util.UUID
import kotlin.math.abs

private sealed interface KeyCaptureTarget {
    data class SingleKey(val nodeId: String) : KeyCaptureTarget
    data class JoystickKey(val nodeId: String, val direction: JoystickDirection) : KeyCaptureTarget
    data object EditGKey : KeyCaptureTarget
}

class OverlayWindowController(
    context: Context,
    private val profileRepository: ProfileRepository,
    private val validator: MappingValidator,
    private val nativeBridge: NativeEngineBridge,
    private val logRepository: LogRepository,
    private val displayOverrideManager: com.relicmp.noxora.core.display.DisplayOverrideManager,
    private val serviceScope: kotlinx.coroutines.CoroutineScope,
    private val isGameInForeground: () -> Boolean,
    private val onExitRequested: () -> Unit
) {
    private val themedContext = ContextThemeWrapper(context.applicationContext, R.style.Theme_RelicMousePro)
    private val windowManager = context.applicationContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val inflater = LayoutInflater.from(themedContext)
    private val mainHandler = Handler(Looper.getMainLooper())

    private var attached = false
    private var panelVisible = false
    private var activeCaptureTarget: KeyCaptureTarget? = null
    private var captureDeadlineMs: Long = 0L
    private var lastRenderedCaptureSec: Int = -1
    private var selectedNodeId: String? = null
    private var workingProfile: GameProfileData? = null
    private var macroTextWatcher: TextWatcher? = null
    private var updatingMacroText = false

    private var filterView: VisualFilterOverlayView? = null
    private var filterParams: WindowManager.LayoutParams? = null
    private var deferredFilterAttachRunnable: Runnable? = null
    private var handleView: View? = null
    private var handleParams: WindowManager.LayoutParams? = null
    private var cursorContainer: FrameLayout? = null
    private var cursorParams: WindowManager.LayoutParams? = null
    private var cursorView: CursorOverlayView? = null
    private var crosshairView: com.relicmp.noxora.ui.components.CrosshairOverlayView? = null
    private var hudView: com.relicmp.noxora.ui.components.HudWidgetsOverlayView? = null
    private var canvasView: FrameLayout? = null
    private var canvasParams: WindowManager.LayoutParams? = null
    private var panelView: View? = null
    private var noxoraPanelController: NoxoraOverlayPanelController? = null
    private var canvasEditMode = false
    private var pendingTapNorm: Pair<Float, Float>? = null
    private var filterSectionBinder: OverlayVisualFilterSectionBinder? = null
    private var viewConfigBinder: OverlayViewConfigBinder? = null
    private var displayControlsBinder: com.relicmp.noxora.core.display.DisplayControlsBinder? = null
    private var activeGeometry: DisplayGeometry = DisplayGeometry(
        widthPx = context.applicationContext.resources.displayMetrics.widthPixels.coerceAtLeast(320),
        heightPx = context.applicationContext.resources.displayMetrics.heightPixels.coerceAtLeast(240),
        densityDpi = context.applicationContext.resources.displayMetrics.densityDpi.coerceIn(120, 800)
    )

    private val colorPalette = intArrayOf(
        0xFFFF8A14.toInt(),
        0xFFFFFFFF.toInt(),
        0xFF14161B.toInt(),
        0xFF00C2FF.toInt(),
        0xFF22C55E.toInt(),
        0xFFEF4444.toInt()
    )

    private val cursorIconRes = intArrayOf(
        R.drawable.ic_cursor_1,
        R.drawable.ic_cursor_2,
        R.drawable.ic_cursor_3,
        R.drawable.ic_cursor_4,
        R.drawable.ic_cursor_5,
        R.drawable.ic_cursor_6
    )

    private var panelParams: WindowManager.LayoutParams? = null
    private var lastAttachDurationMs: Long = 0L
    private var lastCursorVisibleState: Boolean? = null

    fun isAttached(): Boolean = attached

    fun isPanelVisible(): Boolean = panelVisible

    fun lastAttachDurationMs(): Long = lastAttachDurationMs

    fun showOverlay() {
        if (attached) return
        if (!android.provider.Settings.canDrawOverlays(themedContext)) {
            logRepository.log(LogCategory.VIEW, "WARN", "Overlay", "Izin SYSTEM_ALERT_WINDOW belum aktif")
            return
        }
        val t0 = System.nanoTime()
        workingProfile = profileRepository.activeProfile.value ?: GameProfileData(
            id = "temp",
            packageName = GameProfileData.PKG_FREE_FIRE,
            displayName = "Free Fire"
        )
        attachMappingCanvas(editable = false)
        attachTopHandle()
        attachCursorWindow()
        attached = true
        applyOverlayConfig(profileRepository.overlayConfig.value)
        scheduleDeferredFilterAttachIfNeeded()
        lastAttachDurationMs = (System.nanoTime() - t0) / 1_000_000L
        logRepository.log(
            LogCategory.VIEW,
            "INFO",
            "Overlay",
            "Overlay ringan aktif dalam ${lastAttachDurationMs} ms (kursor teratas + handle atas, filter visual lazy)"
        )
    }

    fun hideOverlay() {
        if (!attached) return
        cancelDeferredFilterAttach()
        dismissPanel()
        detachView(panelView)
        panelParams = null
        panelView = null
        noxoraPanelController = null
        filterView?.stopAnimations()
        detachView(filterView)
        filterView = null
        filterParams = null
        detachView(handleView)
        handleView = null
        handleParams = null
        detachView(canvasView)
        canvasView = null
        canvasParams = null
        crosshairView = null
        hudView = null
        cursorView?.stopChoreographer()
        cursorView?.cursorStateProvider = null
        detachView(cursorContainer)
        cursorContainer = null
        cursorParams = null
        cursorView = null
        attached = false
        nativeBridge.updateHandleRect(0f, 0f, 0f, 0f, false)
        nativeBridge.updateOverlayRect(0f, 0f, 0f, 0f, false)
        logRepository.log(LogCategory.VIEW, "INFO", "Overlay", "Semua window overlay dilepas bersih")
    }

    fun releaseLazyPanelOnLowMemory() {
        if (!panelVisible) {
            panelView = null
            panelParams = null
            noxoraPanelController = null
            filterSectionBinder = null
            viewConfigBinder = null
            displayControlsBinder = null
        }
    }

    fun onDisplayGeometryChanged(geometry: DisplayGeometry) {
        activeGeometry = geometry
        if (!attached) return
        val w = geometry.safeWidthPx
        val h = geometry.safeHeightPx
        handleView?.let { hv ->
            handleParams?.let { hp ->
                hp.x = hp.x.coerceIn(0, (w - hp.width).coerceAtLeast(0))
                hp.y = hp.y.coerceIn(0, (h - hp.height).coerceAtLeast(0))
                runCatching { windowManager.updateViewLayout(hv, hp) }
                val slop = HANDLE_HIT_SLOP_DP * hv.resources.displayMetrics.density
                nativeBridge.updateHandleRect(
                    hp.x - slop,
                    hp.y - slop,
                    hp.x + hp.width + slop,
                    hp.y + hp.height + slop,
                    true
                )
            }
        }
        if (panelVisible) {
            panelView?.let { pv ->
                panelParams?.let { pp ->
                    val density = geometry.safeDensityDpi / 160f
                    val (panelW, panelH) = computeBoxPanelDimensions(w, h, density)
                    pp.width = panelW
                    pp.height = panelH
                    runCatching { windowManager.updateViewLayout(pv, pp) }
                    val left = (w - panelW) * 0.5f
                    val top = (h - panelH) * 0.5f
                    nativeBridge.updateOverlayRect(left, top, left + panelW, top + panelH, true)
                }
            }
        }
        filterView?.requestLayout()
        cursorView?.requestLayout()
        refreshCanvasNodes()
    }

    fun applyOverlayConfig(config: OverlayCursorConfig) {
        handleView?.let { hv ->
            hv.alpha = config.handleOpacity.coerceIn(0.2f, 1f)
            handleParams?.let { hp ->
                val sz = (config.floatingIconSizeDp.coerceIn(40f, 72f) * hv.resources.displayMetrics.density).toInt()
                if (hp.width != sz || hp.height != sz) {
                    hp.width = sz
                    hp.height = sz
                    runCatching { windowManager.updateViewLayout(hv, hp) }
                }
            }
        }
        if (panelVisible) {
            panelView?.let { pv ->
                pv.alpha = config.panelOpacity.coerceIn(0.65f, 1f)
                panelParams?.let { pp ->
                    val dm = pv.resources.displayMetrics
                    val (pw, ph) = computeBoxPanelDimensions(dm.widthPixels, dm.heightPixels, dm.density)
                    if (pp.width != pw || pp.height != ph) {
                        pp.width = pw
                        pp.height = ph
                        runCatching { windowManager.updateViewLayout(pv, pp) }
                    }
                }
            }
        }
        cursorView?.applyModel(config.cursorModelId, config.cursorColorArgb, config.cursorOpacity)
        cursorView?.setBatterySaver(config.batterySaverEnabled)
        filterView?.setBatterySaver(config.batterySaverEnabled)
        crosshairView?.setBatterySaver(config.batterySaverEnabled)
        crosshairView?.applyConfig(config.crosshair, viewModeActive = !panelVisible && !nativeBridge.telemetry.value.cursorVisible)
        hudView?.apply {
            showKeystrokes = config.keystrokeHudEnabled
            showTelemetry = config.telemetryHudEnabled
            showTimer = config.matchTimerEnabled
            accentColor = config.themeAccentArgb
            visibility = if (showKeystrokes || showTelemetry || showTimer || radialVisible) View.VISIBLE else View.GONE
            invalidate()
        }
        refreshCanvasNodes()
    }

    fun applyProfileVisualFilter(config: VisualFilterConfigData) {
        workingProfile = workingProfile?.copy(visualFilter = config)
        if (!attached) return
        val evaluated = VisualFilterPresetRegistry.evaluate(config.presetId, config.intensity, config.enabled)
        if (evaluated.active) {
            ensureFilterWindowAttached(config, animateTransition = true)
        } else {
            filterView?.applyConfig(config, animateTransition = false)
        }
        filterSectionBinder?.render(config)
    }

    fun onDisplayOverrideStateChanged(state: com.relicmp.noxora.core.display.DisplayOverrideUiState) {
        displayControlsBinder?.render(state)
    }

    fun updateCursorFrame(x: Float, y: Float, visible: Boolean) {
        cursorView?.updateCursorPosition(x, y, visible)
        val cfg = profileRepository.overlayConfig.value
        if (lastCursorVisibleState != null && lastCursorVisibleState != visible && cfg.editGHapticEnabled) {
            handleView?.performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP)
        }
        lastCursorVisibleState = visible
        crosshairView?.applyConfig(cfg.crosshair, viewModeActive = !panelVisible && !visible)
        hudView?.let { hud ->
            if (cfg.telemetryHudEnabled) {
                val tel = nativeBridge.telemetry.value
                val ms = tel.inputLatencyUs / 1000.0f
                hud.telemetryText = "${tel.eventsPerSec} Hz | ${String.format("%.1f", ms)} ms"
                hud.invalidate()
            }
            if (hud.radialVisible) {
                hud.updateRadialSelection(x, y)
            }
        }
    }

    private fun currentVisualFilterConfig(): VisualFilterConfigData {
        return workingProfile?.visualFilter
            ?: profileRepository.activeProfile.value?.visualFilter
            ?: VisualFilterConfigData()
    }

    private fun scheduleDeferredFilterAttachIfNeeded() {
        cancelDeferredFilterAttach()
        val cfg = currentVisualFilterConfig()
        val evaluated = VisualFilterPresetRegistry.evaluate(cfg.presetId, cfg.intensity, cfg.enabled)
        if (!evaluated.active) return
        val task = Runnable {
            deferredFilterAttachRunnable = null
            if (!attached) return@Runnable
            ensureFilterWindowAttached(currentVisualFilterConfig(), animateTransition = true)
        }
        deferredFilterAttachRunnable = task
        mainHandler.postDelayed(task, DEFERRED_FILTER_ATTACH_DELAY_MS)
    }

    private fun cancelDeferredFilterAttach() {
        deferredFilterAttachRunnable?.let { mainHandler.removeCallbacks(it) }
        deferredFilterAttachRunnable = null
    }

    private fun ensureFilterWindowAttached(config: VisualFilterConfigData, animateTransition: Boolean) {
        val existing = filterView
        if (existing != null) {
            existing.setBatterySaver(profileRepository.overlayConfig.value.batterySaverEnabled)
            existing.applyConfig(config, animateTransition = animateTransition)
            return
        }
        val view = VisualFilterOverlayView(themedContext).apply {
            setBatterySaver(profileRepository.overlayConfig.value.batterySaverEnabled)
        }
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            filterWindowFlags(),
            PixelFormat.TRANSLUCENT
        ).apply {
            alpha = 0.25f
        }
        runCatching {
            windowManager.addView(view, params)
            filterView = view
            filterParams = params
            enforceStrictZOrder()
            view.applyConfig(config, animateTransition = animateTransition)
            logRepository.log(
                LogCategory.VIEW,
                "INFO",
                "VisualFilter",
                "Lapisan visual Pengubah aktif (${config.presetId}, ${config.intensity}%) di bawah kursor & menu"
            )
        }
    }

    private fun enforceStrictZOrder() {
        reAddAbove(canvasView, canvasParams)
        reAddAbove(handleView, handleParams)
        if (panelVisible) {
            reAddAbove(panelView, panelParams)
        }
        bringCursorToFront()
    }

    private fun bringCursorToFront() {
        reAddAbove(cursorContainer, cursorParams)
    }

    private fun reAddAbove(view: View?, params: WindowManager.LayoutParams?) {
        if (view == null || params == null) return
        runCatching {
            windowManager.removeViewImmediate(view)
            windowManager.addView(view, params)
        }
    }

    private fun attachCursorWindow() {
        val container = FrameLayout(themedContext)
        val hud = com.relicmp.noxora.ui.components.HudWidgetsOverlayView(themedContext).apply {
            visibility = View.GONE
        }
        container.addView(hud, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        ))
        val ch = com.relicmp.noxora.ui.components.CrosshairOverlayView(themedContext).apply {
            visibility = View.GONE
        }
        container.addView(ch, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        ))
        val cursor = CursorOverlayView(themedContext).apply {
            onFrameMeasuredUs = { frameUs -> nativeBridge.updateFrameTimeUs(frameUs) }
            cursorStateProvider = { outBuf ->
                if (nativeBridge.isDaemonRingsAttached()) nativeBridge.readCursorInto(outBuf) else false
            }
        }
        container.addView(cursor, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT,
            FrameLayout.LayoutParams.WRAP_CONTENT
        ))
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            cursorWindowFlags(),
            PixelFormat.TRANSLUCENT
        ).apply {
            alpha = 0.50f
        }
        runCatching {
            windowManager.addView(container, params)
            cursor.startChoreographer()
            cursorContainer = container
            cursorParams = params
            cursorView = cursor
            crosshairView = ch
            hudView = hud
        }
    }

    private fun attachTopHandle() {
        val view = inflater.inflate(R.layout.overlay_circle_handle, null)
        view.findViewById<ImageView>(R.id.overlay_handle_logo)?.apply {
            clipToOutline = true
            outlineProvider = object : android.view.ViewOutlineProvider() {
                override fun getOutline(v: View, outline: android.graphics.Outline) {
                    outline.setOval(0, 0, v.width, v.height)
                }
            }
        }
        val cfg = profileRepository.overlayConfig.value
        val dm = themedContext.resources.displayMetrics
        val sizePx = (cfg.floatingIconSizeDp.coerceIn(40f, 72f) * dm.density).toInt()
        val hitSlopPx = HANDLE_HIT_SLOP_DP * dm.density
        val touchSlopPx = android.view.ViewConfiguration.get(themedContext).scaledTouchSlop
        val maxInitX = (activeGeometry.safeWidthPx - sizePx).coerceAtLeast(0)
        val maxInitY = (activeGeometry.safeHeightPx - sizePx).coerceAtLeast(0)
        val params = WindowManager.LayoutParams(
            sizePx,
            sizePx,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            handleWindowFlags(),
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = if (cfg.floatingX >= 0) cfg.floatingX.coerceIn(0, maxInitX) else (12 * dm.density).toInt()
            y = if (cfg.floatingY >= 0) cfg.floatingY.coerceIn(0, maxInitY) else (HANDLE_TOP_MARGIN_DP * dm.density).toInt()
        }

        fun publishHandleBounds() {
            val curW = params.width.coerceAtLeast(sizePx)
            nativeBridge.updateHandleRect(
                params.x - hitSlopPx,
                params.y - hitSlopPx,
                params.x + curW + hitSlopPx,
                params.y + curW + hitSlopPx,
                true
            )
        }

        var downRawX = 0f
        var downRawY = 0f
        var startX = 0
        var startY = 0
        var dragging = false
        view.setOnTouchListener { v, event ->
            val curW = params.width.coerceAtLeast(sizePx)
            val maxX = (activeGeometry.safeWidthPx - curW).coerceAtLeast(0)
            val maxY = (activeGeometry.safeHeightPx - curW).coerceAtLeast(0)
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downRawX = event.rawX
                    downRawY = event.rawY
                    startX = params.x
                    startY = params.y
                    dragging = false
                    v.isPressed = true
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - downRawX).toInt()
                    val dy = (event.rawY - downRawY).toInt()
                    if (!dragging && (abs(dx) > touchSlopPx || abs(dy) > touchSlopPx)) {
                        dragging = true
                    }
                    if (dragging) {
                        params.x = (startX + dx).coerceIn(0, maxX)
                        params.y = (startY + dy).coerceIn(0, maxY)
                        runCatching { windowManager.updateViewLayout(v, params) }
                        publishHandleBounds()
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    v.isPressed = false
                    if (!dragging) {
                        v.performClick()
                    } else {
                        if (profileRepository.overlayConfig.value.snapToEdgeEnabled) {
                            params.x = if (params.x + curW / 2 < activeGeometry.safeWidthPx / 2) 0 else maxX
                            runCatching { windowManager.updateViewLayout(v, params) }
                        }
                        publishHandleBounds()
                        profileRepository.updateOverlayConfig {
                            it.copy(floatingX = params.x, floatingY = params.y)
                        }
                    }
                    true
                }
                MotionEvent.ACTION_CANCEL -> {
                    v.isPressed = false
                    true
                }
                else -> false
            }
        }
        view.setOnClickListener { togglePanel() }
        view.setOnGenericMotionListener { _, ev ->
            if (!nativeBridge.isDaemonRingsAttached() &&
                (ev.actionMasked == MotionEvent.ACTION_HOVER_MOVE || ev.actionMasked == MotionEvent.ACTION_HOVER_ENTER)
            ) {
                cursorView?.updateCursorPosition(ev.rawX, ev.rawY, true)
                true
            } else {
                false
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            view.pointerIcon = android.view.PointerIcon.getSystemIcon(themedContext, android.view.PointerIcon.TYPE_NULL)
        }

        runCatching {
            windowManager.addView(view, params)
            handleView = view
            handleParams = params
            publishHandleBounds()
        }
    }

    private fun attachMappingCanvas(editable: Boolean) {
        val canvas = FrameLayout(themedContext)
        val flags = if (editable) {
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
        } else {
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
        }
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            flags,
            PixelFormat.TRANSLUCENT
        ).apply {
            alpha = if (editable) 1.0f else 0.35f
        }

        val gestureDetector = GestureDetector(themedContext, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent): Boolean = canvasEditMode

            override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                if (canvasEditMode) {
                    pendingTapNorm = Pair(
                        (e.x / activeGeometry.safeWidthPx.coerceAtLeast(1)).coerceIn(0.06f, 0.94f),
                        (e.y / activeGeometry.safeHeightPx.coerceAtLeast(1)).coerceIn(0.06f, 0.94f)
                    )
                    if (!panelVisible) {
                        openPanelToMappingEditor()
                    } else {
                        showInlineTypePicker(e.x, e.y)
                    }
                    return true
                }
                return false
            }

            override fun onDoubleTap(e: MotionEvent): Boolean {
                if (canvasEditMode) {
                    pendingTapNorm = Pair(
                        (e.x / activeGeometry.safeWidthPx.coerceAtLeast(1)).coerceIn(0.06f, 0.94f),
                        (e.y / activeGeometry.safeHeightPx.coerceAtLeast(1)).coerceIn(0.06f, 0.94f)
                    )
                    if (!panelVisible) {
                        openPanelToMappingEditor()
                    } else {
                        showInlineTypePicker(e.x, e.y)
                    }
                    return true
                }
                return false
            }
        })

        canvas.setOnTouchListener { _, ev ->
            if (canvasEditMode) {
                gestureDetector.onTouchEvent(ev)
                true
            } else {
                false
            }
        }
        canvas.setOnGenericMotionListener { _, ev ->
            if (!nativeBridge.isDaemonRingsAttached() &&
                (ev.actionMasked == MotionEvent.ACTION_HOVER_MOVE || ev.actionMasked == MotionEvent.ACTION_HOVER_ENTER)
            ) {
                cursorView?.updateCursorPosition(ev.rawX, ev.rawY, true)
                true
            } else {
                false
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            canvas.pointerIcon = android.view.PointerIcon.getSystemIcon(themedContext, android.view.PointerIcon.TYPE_NULL)
        }

        runCatching {
            windowManager.addView(canvas, params)
            canvasView = canvas
            canvasParams = params
            refreshCanvasNodes()
        }
    }

    private fun setCanvasEditable(editable: Boolean) {
        val canvas = canvasView ?: return
        val params = canvasParams ?: return
        params.flags = if (editable) {
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
        } else {
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
        }
        params.alpha = if (editable) 1.0f else 0.35f
        runCatching { windowManager.updateViewLayout(canvas, params) }
        if (!editable) {
            canvas.visibility = if (profileRepository.overlayConfig.value.hideMappingVisuals) View.GONE else View.VISIBLE
        } else {
            canvas.visibility = View.VISIBLE
        }
        refreshCanvasNodes()
    }

    private fun refreshCanvasNodes() {
        val canvas = canvasView ?: return
        canvas.removeAllViews()
        val config = profileRepository.overlayConfig.value
        if (config.hideMappingVisuals && !panelVisible && !canvasEditMode) {
            return
        }
        val profile = workingProfile ?: return
        val density = activeGeometry.safeDensityDpi / 160f
        val screenW = activeGeometry.safeWidthPx.toFloat().coerceAtLeast(1f)
        val screenH = activeGeometry.safeHeightPx.toFloat().coerceAtLeast(1f)

        for (node in profile.nodes) {
            val nodeView = inflater.inflate(R.layout.overlay_mapping_node, canvas, false)
            val sizePx = (node.sizeDp * density).toInt().coerceIn(44, 240)
            val lp = FrameLayout.LayoutParams(sizePx, sizePx)
            nodeView.layoutParams = lp
            nodeView.x = (node.xNorm * screenW - sizePx * 0.5f).coerceIn(0f, screenW - sizePx)
            nodeView.y = (node.yNorm * screenH - sizePx * 0.5f).coerceIn(0f, screenH - sizePx)

            val label = nodeView.findViewById<TextView>(R.id.node_key_label)
            val icon = nodeView.findViewById<ImageView>(R.id.node_type_icon)
            val defaultLbl = when (node.type) {
                MappingNodeType.JOYSTICK -> "${KeyCodeFormatter.labelFor(node.keyUp)}${KeyCodeFormatter.labelFor(node.keyLeft)}${KeyCodeFormatter.labelFor(node.keyDown)}${KeyCodeFormatter.labelFor(node.keyRight)}"
                MappingNodeType.VIEW -> "VIEW"
                else -> KeyCodeFormatter.labelFor(node.keyCode)
            }
            label.text = node.customLabel.ifBlank { defaultLbl }
            icon.setImageResource(iconForType(node.type))
            if (node.customColorArgb != 0) {
                label.setTextColor(node.customColorArgb)
                icon.setColorFilter(node.customColorArgb)
            }

            if (canvasEditMode) {
                var startRawX = 0f
                var startRawY = 0f
                var origX = 0f
                var origY = 0f
                val nodeTapDetector = GestureDetector(themedContext, object : GestureDetector.SimpleOnGestureListener() {
                    override fun onDoubleTap(e: MotionEvent): Boolean {
                        selectedNodeId = node.id
                        if (!panelVisible) {
                            openPanelToMappingEditor()
                        } else {
                            noxoraPanelController?.renderAll()
                        }
                        return true
                    }
                })
                nodeView.setOnTouchListener { v, ev ->
                    nodeTapDetector.onTouchEvent(ev)
                    when (ev.actionMasked) {
                        MotionEvent.ACTION_DOWN -> {
                            startRawX = ev.rawX
                            startRawY = ev.rawY
                            origX = v.x
                            origY = v.y
                            selectedNodeId = node.id
                            bindSelectedNodeEditor()
                            true
                        }
                        MotionEvent.ACTION_MOVE -> {
                            var xNorm = ((origX + (ev.rawX - startRawX)) + sizePx * 0.5f) / screenW
                            var yNorm = ((origY + (ev.rawY - startRawY)) + sizePx * 0.5f) / screenH
                            if (profileRepository.overlayConfig.value.snapGridEnabled) {
                                xNorm = kotlin.math.round(xNorm / 0.025f) * 0.025f
                                yNorm = kotlin.math.round(yNorm / 0.025f) * 0.025f
                            }
                            xNorm = xNorm.coerceIn(0.03f, 0.97f)
                            yNorm = yNorm.coerceIn(0.03f, 0.97f)
                            v.x = (xNorm * screenW - sizePx * 0.5f).coerceIn(0f, screenW - sizePx)
                            v.y = (yNorm * screenH - sizePx * 0.5f).coerceIn(0f, screenH - sizePx)
                            updateNodePosition(node.id, xNorm, yNorm)
                            true
                        }
                        MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                            selectedNodeId = node.id
                            persistWorkingProfile(syncNative = true)
                            bindSelectedNodeEditor()
                            if (panelVisible) {
                                noxoraPanelController?.renderAll()
                            }
                            true
                        }
                        else -> false
                    }
                }
            }
            canvas.addView(nodeView)
        }
    }

    private fun openPanelToMappingEditor() {
        if (!panelVisible) {
            openPanel()
        }
        noxoraPanelController?.openMappingEditor()
    }

    private fun persistWorkingProfile(syncNative: Boolean) {
        val current = workingProfile ?: return
        val saved = current.copy(updatedAtMs = System.currentTimeMillis())
        workingProfile = saved
        profileRepository.saveProfile(saved)
        if (syncNative) {
            nativeBridge.applyProfile(saved, profileRepository.overlayConfig.value.cursorSpeed)
        }
    }

    private fun togglePanel() {
        if (panelVisible) {
            dismissPanel()
        } else {
            openPanel()
        }
    }

    private fun computeBoxPanelDimensions(screenW: Int, screenH: Int, density: Float): Pair<Int, Int> {
        val cfg = profileRepository.overlayConfig.value
        val (maxWdp, hRatio) = when (cfg.panelSizeMode) {
            "COMPACT" -> 420f to 0.72f
            "LARGE" -> 580f to 0.86f
            else -> 490f to 0.78f
        }
        val maxAvailW = (screenW - (24 * density).toInt()).coerceAtLeast(280)
        val maxAvailH = (screenH - (32 * density).toInt()).coerceAtLeast(240)
        val panelH = (screenH * hRatio).toInt().coerceIn(240, maxAvailH)
        val targetBoxW = (maxWdp * density).toInt().coerceAtMost((panelH * 1.35f).toInt())
        val panelW = targetBoxW.coerceIn(300, maxAvailW)
        return panelW to panelH
    }

    private fun openPanel() {
        if (panelVisible) return
        val panel = panelView ?: inflater.inflate(R.layout.overlay_noxora_panel, null).also { root ->
            panelView = root
            val controller = NoxoraOverlayPanelController(
                context = themedContext,
                profileRepository = profileRepository,
                nativeBridge = nativeBridge,
                displayOverrideManager = displayOverrideManager,
                serviceScope = serviceScope,
                onRequestFocus = { focusable -> setPanelFocusable(focusable) },
                onMinimize = { dismissPanel() },
                onClose = { onExitRequested() },
                onOverlayVisualsChanged = {
                    applyOverlayConfig(profileRepository.overlayConfig.value)
                    workingProfile = profileRepository.activeProfile.value
                    workingProfile?.visualFilter?.let { applyProfileVisualFilter(it) }
                },
                onResetFloatingPosition = {
                    val dmLocal = themedContext.resources.displayMetrics
                    val defX = (12 * dmLocal.density).toInt()
                    val defY = (HANDLE_TOP_MARGIN_DP * dmLocal.density).toInt()
                    profileRepository.updateOverlayConfig { it.copy(floatingX = defX, floatingY = defY) }
                    handleParams?.let { hp ->
                        hp.x = defX
                        hp.y = defY
                        handleView?.let { hv -> runCatching { windowManager.updateViewLayout(hv, hp) } }
                    }
                },
                mappingBridge = object : NoxoraMappingEditorBridge {
                    override fun getWorkingProfile(): GameProfileData? = workingProfile
                    override fun getSelectedNodeId(): String? = selectedNodeId
                    override fun selectNode(nodeId: String) {
                        selectedNodeId = nodeId
                        refreshCanvasNodes()
                    }
                    override fun addNode(type: MappingNodeType) {
                        addNewNode(type)
                    }
                    override fun deleteSelectedNode() {
                        val targetId = selectedNodeId ?: return
                        val current = workingProfile ?: return
                        cancelKeyCapture(showNotice = false)
                        workingProfile = current.copy(nodes = current.nodes.filterNot { it.id == targetId })
                        selectedNodeId = workingProfile?.nodes?.firstOrNull()?.id
                        persistWorkingProfile(syncNative = true)
                        refreshCanvasNodes()
                    }
                    override fun updateSelectedNodeSize(sizeDp: Float) {
                        mutateSelectedNode { it.copy(sizeDp = sizeDp.coerceIn(32f, 140f)) }
                        persistWorkingProfile(syncNative = true)
                    }
                    override fun updateSelectedMacroInterval(intervalMs: Int) {
                        mutateSelectedNode { it.copy(macroIntervalMs = intervalMs.coerceIn(1, 1000)) }
                        persistWorkingProfile(syncNative = true)
                    }
                    override fun saveProfile() {
                        persistWorkingProfile(syncNative = true)
                    }
                    override fun startKeyCaptureForNode(nodeId: String) {
                        selectedNodeId = nodeId
                        startKeyCapture(KeyCaptureTarget.SingleKey(nodeId))
                    }
                    override fun startKeyCaptureForJoystick(nodeId: String, direction: JoystickDirection) {
                        selectedNodeId = nodeId
                        startKeyCapture(KeyCaptureTarget.JoystickKey(nodeId, direction))
                    }
                    override fun startKeyCaptureForEditG() {
                        startKeyCapture(KeyCaptureTarget.EditGKey)
                    }
                    override fun cancelKeyCapture() {
                        cancelKeyCapture(showNotice = true)
                    }
                    override fun isKeyCaptureActive(): Boolean = activeCaptureTarget != null
                    override fun getCaptureRemainingSec(): Int =
                        (((captureDeadlineMs - System.currentTimeMillis()).coerceAtLeast(0L) + 999L) / 1000L).toInt()
                    override fun duplicateSelectedNode() {
                        val targetId = selectedNodeId ?: return
                        val current = workingProfile ?: return
                        val src = current.nodes.firstOrNull { it.id == targetId } ?: return
                        if (validator.validateCanAddType(current.nodes, src.type) is ValidationResult.SingletonExceeded) {
                            showWarning(themedContext.getString(R.string.node_singleton_limit_error, src.type.name))
                            return
                        }
                        val slot = validator.allocateIsolatedSlot(current.nodes, src.type)
                        val copy = src.copy(
                            id = UUID.randomUUID().toString(),
                            xNorm = (src.xNorm + 0.05f).coerceIn(0.05f, 0.95f),
                            yNorm = (src.yNorm + 0.05f).coerceIn(0.05f, 0.95f),
                            keyCode = 0,
                            slotId = slot
                        )
                        workingProfile = current.copy(nodes = current.nodes + copy)
                        selectedNodeId = copy.id
                        persistWorkingProfile(syncNative = true)
                        refreshCanvasNodes()
                    }
                    override fun updateSelectedNodeCustomLabel(label: String) {
                        mutateSelectedNode { it.copy(customLabel = label) }
                        persistWorkingProfile(syncNative = false)
                    }
                    override fun updateSelectedNodeCustomColor(colorArgb: Int) {
                        mutateSelectedNode { it.copy(customColorArgb = colorArgb) }
                        persistWorkingProfile(syncNative = false)
                    }
                    override fun cycleCrosshairTheme() {
                        val themes = com.relicmp.noxora.ui.components.CrosshairOverlayView.THEME_NAMES.map { it.first }
                        profileRepository.updateOverlayConfig { cfg ->
                            val next = themes[(themes.indexOf(cfg.crosshair.shape) + 1) % themes.size]
                            cfg.copy(crosshair = cfg.crosshair.copy(enabled = true, shape = next))
                        }
                        applyOverlayConfig(profileRepository.overlayConfig.value)
                    }
                    override fun panicResetAll() {
                        cancelKeyCapture(showNotice = false)
                        canvasEditMode = false
                        setCanvasEditable(false)
                        nativeBridge.setMode(com.relicmp.noxora.domain.protocol.RelicBinaryProtocol.MODE_UI)
                        displayOverrideManager.restoreOriginalAsync("Panic Reset Darurat")
                    }
                },
                onToggleCanvasEditMode = {
                    canvasEditMode = !canvasEditMode
                    setCanvasEditable(canvasEditMode)
                    if (canvasEditMode) {
                        dismissPanel()
                    }
                },
                isCanvasEditMode = { canvasEditMode }
            )
            controller.bind(root)
            noxoraPanelController = controller
        }
        noxoraPanelController?.renderAll()
        val dm = themedContext.resources.displayMetrics
        val (panelW, panelH) = computeBoxPanelDimensions(dm.widthPixels, dm.heightPixels, dm.density)
        val params = WindowManager.LayoutParams(
            panelW,
            panelH,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            panelWindowFlags(focusable = false),
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.CENTER
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            params.blurBehindRadius = 24
        }

        panel.isFocusableInTouchMode = false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            panel.pointerIcon = android.view.PointerIcon.getSystemIcon(themedContext, android.view.PointerIcon.TYPE_NULL)
        }
        panel.setOnKeyListener { _, keyCode, event ->
            if (activeCaptureTarget != null && event.action == KeyEvent.ACTION_DOWN) {
                assignCapturedKey(KeyCodeFormatter.fromAndroidKeyCode(keyCode))
                true
            } else {
                false
            }
        }
        panel.setOnGenericMotionListener { _, event ->
            if (!nativeBridge.isDaemonRingsAttached() &&
                (event.actionMasked == MotionEvent.ACTION_HOVER_MOVE || event.actionMasked == MotionEvent.ACTION_HOVER_ENTER)
            ) {
                cursorView?.updateCursorPosition(event.rawX, event.rawY, true)
            }
            if (activeCaptureTarget != null) {
                val btn = event.actionButton
                val mapped = when (btn) {
                    MotionEvent.BUTTON_PRIMARY -> KeyCodeFormatter.MOUSE_LEFT
                    MotionEvent.BUTTON_SECONDARY -> KeyCodeFormatter.MOUSE_RIGHT
                    MotionEvent.BUTTON_TERTIARY -> KeyCodeFormatter.MOUSE_MIDDLE
                    MotionEvent.BUTTON_BACK -> KeyCodeFormatter.MOUSE_BACK
                    MotionEvent.BUTTON_FORWARD -> KeyCodeFormatter.MOUSE_FORWARD
                    else -> 0
                }
                if (mapped != 0) {
                    assignCapturedKey(mapped)
                    return@setOnGenericMotionListener true
                }
            }
            false
        }

        val left = (dm.widthPixels - panelW) * 0.5f
        val top = (dm.heightPixels - panelH) * 0.5f

        runCatching {
            if (panel.parent != null) {
                runCatching { windowManager.removeViewImmediate(panel) }
            }
            windowManager.addView(panel, params)
            panelParams = params
            panelVisible = true
            setCanvasEditable(canvasEditMode)
            bringCursorToFront()
            panel.alpha = 0f
            MotionSpring.alphaTo(panel, profileRepository.overlayConfig.value.panelOpacity.coerceIn(0.65f, 1f))
            nativeBridge.updateOverlayRect(left, top, left + panelW, top + panelH, true)
            nativeBridge.setMode(com.relicmp.noxora.domain.protocol.RelicBinaryProtocol.MODE_UI)
        }
    }

    private fun setPanelFocusable(focusable: Boolean) {
        val panel = panelView ?: return
        val params = panelParams ?: return
        val desired = panelWindowFlags(focusable)
        if (params.flags != desired) {
            params.flags = desired
            runCatching { windowManager.updateViewLayout(panel, params) }
        }
    }

    private fun dismissPanel() {
        if (!panelVisible) return
        cancelKeyCapture(showNotice = false)
        val viewToDetach = panelView
        viewToDetach?.findViewById<EditText>(R.id.et_noxora_search)?.clearFocus()
        setPanelFocusable(false)
        panelParams = null
        panelVisible = false
        setCanvasEditable(canvasEditMode)
        nativeBridge.updateOverlayRect(0f, 0f, 0f, 0f, false)
        mainHandler.post {
            if (!panelVisible) {
                detachView(viewToDetach)
            }
        }
    }

    private fun wireTwoColumnPanel(root: View) {
        val cfg = profileRepository.overlayConfig.value

        val seekSpeed = root.findViewById<SeekBar>(R.id.seek_cursor_speed)
        val tvSpeed = root.findViewById<TextView>(R.id.tv_cursor_speed_val)
        seekSpeed.progress = ((cfg.cursorSpeed - 0.2f) * 10f).toInt().coerceIn(0, 40)
        tvSpeed.text = "${themedContext.getString(R.string.overlay_cursor_speed)}: ${String.format("%.1fx", cfg.cursorSpeed)}"
        seekSpeed.setOnSeekBarChangeListener(simpleSeek { p ->
            val v = 0.2f + p * 0.1f
            tvSpeed.text = "${themedContext.getString(R.string.overlay_cursor_speed)}: ${String.format("%.1fx", v)}"
            profileRepository.updateOverlayConfig { it.copy(cursorSpeed = v) }
            workingProfile?.let { nativeBridge.applyProfile(it, v) }
        })

        refreshCursorColorSwatches(root)
        refreshCursorModelButtons(root)

        val seekMenuOp = root.findViewById<SeekBar>(R.id.seek_menu_opacity)
        val tvMenuOp = root.findViewById<TextView>(R.id.tv_menu_opacity_val)
        seekMenuOp.progress = ((cfg.handleOpacity - 0.15f) * 100f).toInt().coerceIn(0, 85)
        tvMenuOp.text = "${themedContext.getString(R.string.overlay_menu_opacity)}: ${(cfg.handleOpacity * 100).toInt()}%"
        seekMenuOp.setOnSeekBarChangeListener(simpleSeek { p ->
            val op = (15 + p) / 100f
            tvMenuOp.text = "${themedContext.getString(R.string.overlay_menu_opacity)}: ${(op * 100).toInt()}%"
            profileRepository.updateOverlayConfig { it.copy(handleOpacity = op) }
            applyOverlayConfig(profileRepository.overlayConfig.value)
        })

        val seekCursorOp = root.findViewById<SeekBar>(R.id.seek_cursor_opacity)
        val tvCursorOp = root.findViewById<TextView>(R.id.tv_cursor_opacity_val)
        seekCursorOp.progress = ((cfg.cursorOpacity - 0.15f) * 100f).toInt().coerceIn(0, 85)
        tvCursorOp.text = "${themedContext.getString(R.string.overlay_cursor_opacity)}: ${(cfg.cursorOpacity * 100).toInt()}%"
        seekCursorOp.setOnSeekBarChangeListener(simpleSeek { p ->
            val op = (15 + p) / 100f
            tvCursorOp.text = "${themedContext.getString(R.string.overlay_cursor_opacity)}: ${(op * 100).toInt()}%"
            profileRepository.updateOverlayConfig { it.copy(cursorOpacity = op) }
            applyOverlayConfig(profileRepository.overlayConfig.value)
        })

        val swHide = root.findViewById<SwitchMaterial>(R.id.switch_hide_mapping)
        swHide.isChecked = cfg.hideMappingVisuals
        swHide.setOnCheckedChangeListener { _, checked ->
            profileRepository.updateOverlayConfig { it.copy(hideMappingVisuals = checked) }
            applyOverlayConfig(profileRepository.overlayConfig.value)
        }

        root.findViewById<Button>(R.id.btn_overlay_exit).setOnClickListener {
            hideOverlay()
            onExitRequested()
        }

        root.findViewById<Button>(R.id.btn_mapping_add).setOnClickListener {
            showInlineTypePicker(null, null)
        }

        root.findViewById<Button>(R.id.btn_mapping_save).setOnClickListener {
            val current = workingProfile ?: return@setOnClickListener
            when (val res = validator.validateProfile(current)) {
                ValidationResult.Valid -> {
                    profileRepository.saveProfile(current)
                    nativeBridge.applyProfile(current, profileRepository.overlayConfig.value.cursorSpeed)
                    showWarning(themedContext.getString(R.string.common_saved))
                }
                is ValidationResult.DuplicateKey -> {
                    showWarning(themedContext.getString(R.string.node_duplicate_key_error, res.keyLabel))
                }
                is ValidationResult.SingletonExceeded -> {
                    showWarning(themedContext.getString(R.string.node_singleton_limit_error, res.type.name))
                }
                is ValidationResult.InvalidMacroInterval -> {
                    showWarning("Interval makro harus 1–1000 ms.")
                }
            }
        }

        root.findViewById<Button>(R.id.btn_mapping_close).setOnClickListener {
            dismissPanel()
        }

        val pickerContainer = root.findViewById<LinearLayout>(R.id.container_node_type_picker)
        pickerContainer.removeAllViews()
        val types = listOf(
            MappingNodeType.CLICK to R.string.node_type_click,
            MappingNodeType.MACRO to R.string.node_type_macro,
            MappingNodeType.VIEW to R.string.node_type_view,
            MappingNodeType.JOYSTICK to R.string.node_type_joystick,
            MappingNodeType.TYPING_MODE to R.string.node_type_typing
        )
        for ((type, labelRes) in types) {
            val btn = Button(themedContext, null, 0, R.style.Widget_Relic_GlassPillButton).apply {
                text = themedContext.getString(labelRes)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = 6 }
                setOnClickListener {
                    addNewNode(type)
                    pickerContainer.visibility = View.GONE
                }
            }
            pickerContainer.addView(btn)
        }

        val binder = OverlayVisualFilterSectionBinder(
            context = themedContext,
            root = root,
            currentConfigProvider = { currentVisualFilterConfig() },
            onConfigChanged = { updatedFilter ->
                onVisualFilterChanged(updatedFilter)
            }
        )
        binder.initialize()
        filterSectionBinder = binder

        val vcBinder = OverlayViewConfigBinder(
            context = themedContext,
            root = root,
            currentConfigProvider = { workingProfile?.viewConfig ?: ViewConfigData() },
            onConfigChanged = { updatedView ->
                val current = workingProfile ?: return@OverlayViewConfigBinder
                val saved = current.copy(viewConfig = updatedView)
                workingProfile = saved
                profileRepository.saveProfile(saved)
                nativeBridge.applyProfile(saved, profileRepository.overlayConfig.value.cursorSpeed)
            },
            onRequestEditGKeyCapture = {
                startKeyCapture(KeyCaptureTarget.EditGKey)
                bindSelectedNodeEditor()
            },
            onToggleEditGNow = {
                nativeBridge.toggleEditG()
            }
        )
        vcBinder.initialize()
        viewConfigBinder = vcBinder

        val dispBinder = com.relicmp.noxora.core.display.DisplayControlsBinder(
            context = themedContext,
            root = root,
            displayManager = displayOverrideManager,
            scope = serviceScope,
            isGameInForeground = isGameInForeground,
            currentProfilePresetProvider = {
                workingProfile?.displayPreset
                    ?: profileRepository.activeProfile.value?.displayPreset
                    ?: com.relicmp.noxora.domain.display.DisplayProfilePresetData()
            },
            onProfilePresetChanged = { updatedPreset ->
                val current = workingProfile ?: profileRepository.activeProfile.value
                if (current != null) {
                    val saved = current.copy(displayPreset = updatedPreset)
                    workingProfile = saved
                    profileRepository.saveProfile(saved)
                }
            }
        )
        dispBinder.initialize()
        displayControlsBinder = dispBinder
    }

    private fun onVisualFilterChanged(updatedFilter: VisualFilterConfigData) {
        val sanitized = updatedFilter.copy(
            presetId = if (VisualFilterPresetRegistry.isKnownPreset(updatedFilter.presetId)) {
                updatedFilter.presetId
            } else {
                VisualFilterPresetRegistry.ID_NONE
            },
            intensity = updatedFilter.intensity.coerceIn(0, 100)
        )
        val currentProfile = workingProfile ?: profileRepository.activeProfile.value
        if (currentProfile != null) {
            val savedProfile = currentProfile.copy(visualFilter = sanitized)
            workingProfile = savedProfile
            profileRepository.saveProfile(savedProfile)
        }
        cancelDeferredFilterAttach()
        val evaluated = VisualFilterPresetRegistry.evaluate(sanitized.presetId, sanitized.intensity, sanitized.enabled)
        if (evaluated.active) {
            ensureFilterWindowAttached(sanitized, animateTransition = true)
        } else {
            filterView?.applyConfig(sanitized, animateTransition = false)
        }
    }

    private fun refreshCursorColorSwatches(root: View) {
        val colorRow = root.findViewById<LinearLayout>(R.id.row_cursor_colors)
        colorRow.removeAllViews()
        val activeColor = profileRepository.overlayConfig.value.cursorColorArgb
        val density = themedContext.resources.displayMetrics.density
        val swatchSize = (32 * density).toInt()
        for (colorInt in colorPalette) {
            val selected = (colorInt == activeColor)
            val holder = FrameLayout(themedContext).apply {
                layoutParams = LinearLayout.LayoutParams(swatchSize + 8, swatchSize + 8).apply {
                    marginEnd = 8
                }
                setPadding(4, 4, 4, 4)
                background = if (selected) {
                    ContextCompat.getDrawable(themedContext, R.drawable.bg_chip_active)
                } else {
                    null
                }
                setOnClickListener {
                    profileRepository.updateOverlayConfig { it.copy(cursorColorArgb = colorInt) }
                    applyOverlayConfig(profileRepository.overlayConfig.value)
                    refreshCursorColorSwatches(root)
                }
            }
            val dot = View(themedContext).apply {
                layoutParams = FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT
                )
                background = ContextCompat.getDrawable(themedContext, R.drawable.bg_orange_orb)?.mutate()?.apply {
                    setTint(colorInt)
                }
            }
            holder.addView(dot)
            colorRow.addView(holder)
        }
    }

    private fun refreshCursorModelButtons(root: View) {
        val modelRow = root.findViewById<LinearLayout>(R.id.row_cursor_models)
        modelRow.removeAllViews()
        val activeModel = profileRepository.overlayConfig.value.cursorModelId
        val modelSize = (38 * themedContext.resources.displayMetrics.density).toInt()
        cursorIconRes.forEachIndexed { idx, resId ->
            val iv = ImageView(themedContext).apply {
                layoutParams = LinearLayout.LayoutParams(modelSize, modelSize).apply { marginEnd = 8 }
                setPadding(6, 6, 6, 6)
                setImageResource(resId)
                background = ContextCompat.getDrawable(
                    themedContext,
                    if (activeModel == idx) R.drawable.bg_chip_active else R.drawable.bg_chip_inactive
                )
                setOnClickListener {
                    profileRepository.updateOverlayConfig { it.copy(cursorModelId = idx) }
                    applyOverlayConfig(profileRepository.overlayConfig.value)
                    refreshCursorModelButtons(root)
                }
            }
            modelRow.addView(iv)
        }
    }

    private fun showInlineTypePicker(xPx: Float?, yPx: Float?) {
        val root = panelView ?: return
        val picker = root.findViewById<LinearLayout>(R.id.container_node_type_picker) ?: return
        picker.tag = if (xPx != null && yPx != null) Pair(xPx, yPx) else null
        picker.visibility = if (xPx != null && yPx != null) {
            View.VISIBLE
        } else if (picker.visibility == View.VISIBLE) {
            View.GONE
        } else {
            View.VISIBLE
        }
    }

    private fun addNewNode(type: MappingNodeType) {
        val profile = workingProfile ?: return
        when (validator.validateCanAddType(profile.nodes, type)) {
            is ValidationResult.SingletonExceeded -> {
                showWarning(themedContext.getString(R.string.node_singleton_limit_error, type.name))
                return
            }
            else -> {}
        }
        val slot = validator.allocateIsolatedSlot(profile.nodes, type)
        val dm = themedContext.resources.displayMetrics
        val pickerTag = panelView?.findViewById<LinearLayout>(R.id.container_node_type_picker)?.tag
        val customCoords = pickerTag as? Pair<*, *>
        val tapX = pendingTapNorm?.first ?: (customCoords?.first as? Float)?.let { (it / dm.widthPixels.coerceAtLeast(1)).coerceIn(0.06f, 0.94f) }
        val tapY = pendingTapNorm?.second ?: (customCoords?.second as? Float)?.let { (it / dm.heightPixels.coerceAtLeast(1)).coerceIn(0.06f, 0.94f) }
        pendingTapNorm = null

        val offsetStep = (profile.nodes.size % 6) * 0.045f
        val defaultX = tapX ?: when (type) {
            MappingNodeType.JOYSTICK -> 0.18f
            MappingNodeType.VIEW -> 0.68f
            else -> (0.42f + offsetStep).coerceIn(0.10f, 0.90f)
        }
        val defaultY = tapY ?: when (type) {
            MappingNodeType.JOYSTICK -> 0.72f
            MappingNodeType.VIEW -> 0.50f
            else -> (0.48f + (profile.nodes.size / 6) * 0.05f).coerceIn(0.10f, 0.90f)
        }
        val defaultTypingKey = if (type == MappingNodeType.TYPING_MODE) {
            if (validator.validateKeyAssignment(profile, "pending", 50) is ValidationResult.Valid) 50 else 0
        } else {
            0
        }
        val newNode = MappingNodeData(
            id = UUID.randomUUID().toString(),
            type = type,
            xNorm = defaultX,
            yNorm = defaultY,
            sizeDp = if (type == MappingNodeType.JOYSTICK) 96f else 56f,
            keyCode = defaultTypingKey,
            macroIntervalMs = 40,
            slotId = slot
        )
        workingProfile = profile.copy(nodes = profile.nodes + newNode)
        selectedNodeId = newNode.id
        persistWorkingProfile(syncNative = true)
        showWarning(null)
        refreshCanvasNodes()
        refreshNodesListInPanel()
        bindSelectedNodeEditor()
        noxoraPanelController?.renderAll()
    }

    private fun updateNodePosition(nodeId: String, xNorm: Float, yNorm: Float) {
        val profile = workingProfile ?: return
        workingProfile = profile.copy(
            nodes = profile.nodes.map { if (it.id == nodeId) it.copy(xNorm = xNorm, yNorm = yNorm) else it }
        )
        val selected = workingProfile?.nodes?.firstOrNull { it.id == selectedNodeId }
        if (selected?.type == MappingNodeType.VIEW) {
            panelView?.findViewById<TextView>(R.id.tv_view_area_summary)?.text =
                "Anchor View: ${(selected.xNorm * 100).toInt()}%, ${(selected.yNorm * 100).toInt()}% • Ukuran ${selected.sizeDp.toInt()} dp"
        }
    }

    private fun refreshNodesListInPanel() {
        val root = panelView ?: return
        val list = root.findViewById<LinearLayout>(R.id.container_nodes_list) ?: return
        list.removeAllViews()
        val profile = workingProfile ?: return
        for (node in profile.nodes) {
            val keySummary = when (node.type) {
                MappingNodeType.JOYSTICK -> "${KeyCodeFormatter.labelFor(node.keyUp)}/${KeyCodeFormatter.labelFor(node.keyLeft)}/${KeyCodeFormatter.labelFor(node.keyDown)}/${KeyCodeFormatter.labelFor(node.keyRight)}"
                MappingNodeType.VIEW -> "EditG ${KeyCodeFormatter.labelFor(profile.viewConfig.editGKeyCode)}"
                else -> KeyCodeFormatter.labelFor(node.keyCode)
            }
            val selected = (node.id == selectedNodeId)
            val row = Button(themedContext, null, 0, R.style.Widget_Relic_GlassPillButton).apply {
                text = "${node.type.name} • $keySummary (Slot ${node.slotId})"
                background = ContextCompat.getDrawable(
                    themedContext,
                    if (selected) R.drawable.bg_chip_active else R.drawable.bg_glass_pill_button
                )
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = 6 }
                setOnClickListener {
                    selectedNodeId = node.id
                    refreshNodesListInPanel()
                    bindSelectedNodeEditor()
                }
            }
            list.addView(row)
        }
    }

    private fun startKeyCapture(target: KeyCaptureTarget) {
        activeCaptureTarget = target
        captureDeadlineMs = System.currentTimeMillis() + KEY_CAPTURE_TIMEOUT_MS
        nativeBridge.setKeyCaptureEnabled(true)
        panelView?.isFocusableInTouchMode = true
        setPanelFocusable(true)
        panelView?.requestFocus()
        updateKeyCaptureBanner()
        mainHandler.removeCallbacks(keyCapturePollRunnable)
        mainHandler.post(keyCapturePollRunnable)
    }

    private fun cancelKeyCapture(showNotice: Boolean) {
        val wasActive = activeCaptureTarget != null
        activeCaptureTarget = null
        mainHandler.removeCallbacks(keyCapturePollRunnable)
        nativeBridge.setKeyCaptureEnabled(false)
        panelView?.isFocusableInTouchMode = false
        setPanelFocusable(false)
        updateKeyCaptureBanner()
        if (wasActive && showNotice) {
            showWarning(themedContext.getString(R.string.node_capture_cancelled))
        }
    }

    private fun updateKeyCaptureBanner() {
        val root = panelView ?: return
        val banner = root.findViewById<LinearLayout>(R.id.container_key_capture_banner)
        val tv = root.findViewById<TextView>(R.id.tv_key_capture_countdown)
        val btnCancel = root.findViewById<Button>(R.id.btn_cancel_key_capture)
        if (banner == null || tv == null || btnCancel == null) {
            val remSec = if (activeCaptureTarget == null) -1 else (((captureDeadlineMs - System.currentTimeMillis()).coerceAtLeast(0L) + 999L) / 1000L).toInt()
            if (panelVisible && remSec != lastRenderedCaptureSec) {
                lastRenderedCaptureSec = remSec
                noxoraPanelController?.renderAll()
            }
            return
        }
        if (activeCaptureTarget == null) {
            banner.visibility = View.GONE
            return
        }
        val remSec = (((captureDeadlineMs - System.currentTimeMillis()).coerceAtLeast(0L) + 999L) / 1000L).toInt()
        banner.visibility = View.VISIBLE
        tv.text = themedContext.getString(R.string.node_capture_countdown, remSec)
        btnCancel.setOnClickListener {
            cancelKeyCapture(showNotice = true)
            bindSelectedNodeEditor()
        }
    }

    private val keyCapturePollRunnable = object : Runnable {
        override fun run() {
            if (activeCaptureTarget == null || !panelVisible) return
            val daemonCode = nativeBridge.consumeCapturedKey()
            if (daemonCode != 0) {
                assignCapturedKey(daemonCode)
                return
            }
            if (System.currentTimeMillis() >= captureDeadlineMs) {
                cancelKeyCapture(showNotice = false)
                showWarning(themedContext.getString(R.string.node_capture_timeout))
                bindSelectedNodeEditor()
                return
            }
            updateKeyCaptureBanner()
            mainHandler.postDelayed(this, 50L)
        }
    }

    private fun bindSelectedNodeEditor() {
        val root = panelView ?: return
        val box = root.findViewById<LinearLayout>(R.id.container_selected_node_editor) ?: return
        val profile = workingProfile ?: return
        val node = profile.nodes.firstOrNull { it.id == selectedNodeId }
        if (node == null) {
            box.visibility = View.GONE
            return
        }
        box.visibility = View.VISIBLE
        updateKeyCaptureBanner()
        root.findViewById<TextView>(R.id.tv_selected_node_title).text = "${node.type.name} (Slot ${node.slotId})"

        val btnKey = root.findViewById<Button>(R.id.btn_capture_node_key)
        val joyGroup = root.findViewById<LinearLayout>(R.id.group_joystick_controls)
        val viewGroup = root.findViewById<LinearLayout>(R.id.group_view_controls)

        if (node.type == MappingNodeType.JOYSTICK) {
            btnKey.visibility = View.GONE
            joyGroup.visibility = View.VISIBLE
            viewGroup.visibility = View.GONE

            val btnUp = root.findViewById<Button>(R.id.btn_joy_up)
            val btnDown = root.findViewById<Button>(R.id.btn_joy_down)
            val btnLeft = root.findViewById<Button>(R.id.btn_joy_left)
            val btnRight = root.findViewById<Button>(R.id.btn_joy_right)

            btnUp.text = themedContext.getString(R.string.node_joy_up, KeyCodeFormatter.labelFor(node.keyUp))
            btnDown.text = themedContext.getString(R.string.node_joy_down, KeyCodeFormatter.labelFor(node.keyDown))
            btnLeft.text = themedContext.getString(R.string.node_joy_left, KeyCodeFormatter.labelFor(node.keyLeft))
            btnRight.text = themedContext.getString(R.string.node_joy_right, KeyCodeFormatter.labelFor(node.keyRight))

            btnUp.setOnClickListener { startKeyCapture(KeyCaptureTarget.JoystickKey(node.id, JoystickDirection.UP)) }
            btnDown.setOnClickListener { startKeyCapture(KeyCaptureTarget.JoystickKey(node.id, JoystickDirection.DOWN)) }
            btnLeft.setOnClickListener { startKeyCapture(KeyCaptureTarget.JoystickKey(node.id, JoystickDirection.LEFT)) }
            btnRight.setOnClickListener { startKeyCapture(KeyCaptureTarget.JoystickKey(node.id, JoystickDirection.RIGHT)) }
        } else if (node.type == MappingNodeType.VIEW) {
            btnKey.visibility = View.GONE
            joyGroup.visibility = View.GONE
            viewGroup.visibility = View.VISIBLE
            root.findViewById<TextView>(R.id.tv_view_area_summary).text =
                "Anchor View: ${(node.xNorm * 100).toInt()}%, ${(node.yNorm * 100).toInt()}% • Ukuran ${node.sizeDp.toInt()} dp"
            viewConfigBinder?.render(
                profile.viewConfig,
                capturingEditG = (activeCaptureTarget is KeyCaptureTarget.EditGKey)
            )
        } else {
            btnKey.visibility = View.VISIBLE
            joyGroup.visibility = View.GONE
            viewGroup.visibility = View.GONE
            val capturingThis = (activeCaptureTarget as? KeyCaptureTarget.SingleKey)?.nodeId == node.id
            btnKey.text = if (capturingThis) {
                themedContext.getString(R.string.node_capture_prompt)
            } else {
                "Edit Key: ${KeyCodeFormatter.labelFor(node.keyCode)}"
            }
            btnKey.setOnClickListener {
                startKeyCapture(KeyCaptureTarget.SingleKey(node.id))
                bindSelectedNodeEditor()
            }
        }

        val tvSize = root.findViewById<TextView>(R.id.tv_node_size_val)
        val seekSize = root.findViewById<SeekBar>(R.id.seek_node_size)
        tvSize.text = "Ukuran: ${node.sizeDp.toInt()} dp"
        seekSize.progress = (node.sizeDp - 36f).toInt().coerceIn(0, 120)
        seekSize.setOnSeekBarChangeListener(simpleSeek { p ->
            val dp = (36 + p).toFloat()
            tvSize.text = "Ukuran: ${dp.toInt()} dp"
            mutateSelectedNode { it.copy(sizeDp = dp) }
        })

        val macroGroup = root.findViewById<LinearLayout>(R.id.group_macro_controls)
        val etMacro = root.findViewById<EditText>(R.id.et_macro_interval)
        macroTextWatcher?.let { etMacro.removeTextChangedListener(it) }
        if (node.type == MappingNodeType.MACRO) {
            macroGroup.visibility = View.VISIBLE
            val tvMacro = root.findViewById<TextView>(R.id.tv_macro_interval_val)
            val seekMacro = root.findViewById<SeekBar>(R.id.seek_macro_interval)
            tvMacro.text = "Interval Makro: ${node.macroIntervalMs} ms"
            seekMacro.progress = (node.macroIntervalMs - 1).coerceIn(0, 999)
            updatingMacroText = true
            etMacro.setText(node.macroIntervalMs.toString())
            updatingMacroText = false
            etMacro.setOnTouchListener { _, _ ->
                setPanelFocusable(true)
                false
            }
            seekMacro.setOnSeekBarChangeListener(simpleSeek { p ->
                val ms = (p + 1).coerceIn(1, 1000)
                tvMacro.text = "Interval Makro: $ms ms"
                if (etMacro.text.toString() != ms.toString()) {
                    updatingMacroText = true
                    etMacro.setText(ms.toString())
                    updatingMacroText = false
                }
                mutateSelectedNode { it.copy(macroIntervalMs = ms) }
            })
            val watcher = object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    if (updatingMacroText) return
                    val parsed = s?.toString()?.toIntOrNull() ?: return
                    val ms = parsed.coerceIn(1, 1000)
                    tvMacro.text = "Interval Makro: $ms ms"
                    seekMacro.progress = ms - 1
                    mutateSelectedNode { it.copy(macroIntervalMs = ms) }
                }
            }
            macroTextWatcher = watcher
            etMacro.addTextChangedListener(watcher)
        } else {
            macroGroup.visibility = View.GONE
        }

        root.findViewById<Button>(R.id.btn_delete_selected_node).setOnClickListener {
            cancelKeyCapture(showNotice = false)
            val current = workingProfile ?: return@setOnClickListener
            workingProfile = current.copy(nodes = current.nodes.filterNot { it.id == node.id })
            selectedNodeId = null
            refreshCanvasNodes()
            refreshNodesListInPanel()
            bindSelectedNodeEditor()
        }
    }

    private fun assignCapturedKey(linuxKeyCode: Int) {
        val target = activeCaptureTarget ?: return
        val profile = workingProfile ?: return
        cancelKeyCapture(showNotice = false)
        when (target) {
            is KeyCaptureTarget.SingleKey -> {
                when (val res = validator.validateKeyAssignment(profile, target.nodeId, linuxKeyCode)) {
                    ValidationResult.Valid -> {
                        workingProfile = profile.copy(
                            nodes = profile.nodes.map {
                                if (it.id == target.nodeId) it.copy(keyCode = linuxKeyCode) else it
                            }
                        )
                        persistWorkingProfile(syncNative = true)
                        showWarning(null)
                    }
                    is ValidationResult.DuplicateKey -> {
                        showWarning(themedContext.getString(R.string.node_duplicate_key_error, res.keyLabel))
                    }
                    else -> {}
                }
            }
            is KeyCaptureTarget.JoystickKey -> {
                when (val res = validator.validateJoystickKeyAssignment(profile, target.nodeId, target.direction, linuxKeyCode)) {
                    ValidationResult.Valid -> {
                        workingProfile = profile.copy(
                            nodes = profile.nodes.map {
                                if (it.id == target.nodeId) {
                                    when (target.direction) {
                                        JoystickDirection.UP -> it.copy(keyUp = linuxKeyCode)
                                        JoystickDirection.DOWN -> it.copy(keyDown = linuxKeyCode)
                                        JoystickDirection.LEFT -> it.copy(keyLeft = linuxKeyCode)
                                        JoystickDirection.RIGHT -> it.copy(keyRight = linuxKeyCode)
                                    }
                                } else {
                                    it
                                }
                            }
                        )
                        persistWorkingProfile(syncNative = true)
                        showWarning(null)
                    }
                    is ValidationResult.DuplicateKey -> {
                        showWarning(themedContext.getString(R.string.node_duplicate_key_error, res.keyLabel))
                    }
                    else -> {}
                }
            }
            KeyCaptureTarget.EditGKey -> {
                val updated = profile.copy(viewConfig = profile.viewConfig.copy(editGKeyCode = linuxKeyCode))
                workingProfile = updated
                profileRepository.saveProfile(updated)
                nativeBridge.applyProfile(updated, profileRepository.overlayConfig.value.cursorSpeed)
                showWarning(null)
            }
        }
        refreshCanvasNodes()
        refreshNodesListInPanel()
        bindSelectedNodeEditor()
        if (panelVisible) {
            noxoraPanelController?.renderAll()
        }
    }

    private fun mutateSelectedNode(transform: (MappingNodeData) -> MappingNodeData) {
        val targetId = selectedNodeId ?: return
        val profile = workingProfile ?: return
        workingProfile = profile.copy(
            nodes = profile.nodes.map { if (it.id == targetId) transform(it) else it }
        )
        refreshCanvasNodes()
    }

    private fun showWarning(msg: String?) {
        val tv = panelView?.findViewById<TextView>(R.id.tv_mapping_warning)
        if (tv == null) {
            if (!msg.isNullOrBlank()) {
                android.widget.Toast.makeText(themedContext, msg, android.widget.Toast.LENGTH_SHORT).show()
            }
            return
        }
        if (msg.isNullOrBlank()) {
            tv.visibility = View.GONE
        } else {
            tv.text = msg
            tv.visibility = View.VISIBLE
        }
    }

    private fun iconForType(type: MappingNodeType): Int = when (type) {
        MappingNodeType.CLICK -> R.drawable.ic_node_click
        MappingNodeType.MACRO -> R.drawable.ic_node_macro
        MappingNodeType.VIEW -> R.drawable.ic_node_view
        MappingNodeType.JOYSTICK -> R.drawable.ic_node_joystick
        MappingNodeType.TYPING_MODE -> R.drawable.ic_node_typing
        MappingNodeType.SWIPE -> R.drawable.ic_node_view
        MappingNodeType.RADIAL_MENU -> R.drawable.ic_node_macro
    }

    private fun detachView(view: View?) {
        if (view != null) {
            runCatching { windowManager.removeViewImmediate(view) }
        }
    }

    private fun simpleSeek(onChange: (Int) -> Unit): SeekBar.OnSeekBarChangeListener {
        return object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) onChange(progress)
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        }
    }

    companion object {
        private const val KEY_CAPTURE_TIMEOUT_MS = 8000L
        private const val DEFERRED_FILTER_ATTACH_DELAY_MS = 250L
        private const val HANDLE_SIZE_DP = 52
        private const val HANDLE_HIT_SLOP_DP = 8
        private const val HANDLE_TOP_MARGIN_DP = 12

        val Z_ORDER_LAYERS: List<String> = listOf("FILTER", "CANVAS", "HANDLE", "PANEL", "CURSOR")

        fun filterWindowFlags(): Int {
            return WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
        }

        fun cursorWindowFlags(): Int {
            return WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
        }

        fun handleWindowFlags(): Int {
            return WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
        }

        fun panelWindowFlags(focusable: Boolean): Int {
            var flags = WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
            if (!focusable) {
                flags = flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                flags = flags or WindowManager.LayoutParams.FLAG_BLUR_BEHIND
            }
            return flags
        }
    }
}
