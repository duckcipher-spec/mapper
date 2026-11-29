package com.relicmp.noxora.core.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.relicmp.noxora.R
import com.relicmp.noxora.RelicApplication
import com.relicmp.noxora.core.foreground.UsageStatsFallbackMonitor
import com.relicmp.noxora.core.overlay.OverlayWindowController
import com.relicmp.noxora.data.model.LogCategory
import com.relicmp.noxora.domain.protocol.RelicBinaryProtocol
import com.relicmp.noxora.domain.session.SessionAction
import com.relicmp.noxora.domain.session.SessionEvent
import com.relicmp.noxora.ui.main.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class RelicForegroundService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var wakeLock: PowerManager.WakeLock? = null
    private var overlayController: OverlayWindowController? = null
    private var delayedAttachJob: Job? = null
    private var fallbackMonitorJob: Job? = null
    private var forcedPreviewOverlay = false

    override fun onCreate() {
        super.onCreate()
        val container = RelicApplication.from(this).container
        createNotificationChannel()
        startForegroundCompat(buildOngoingNotification())
        _isRunning.value = true

        container.displayGeometryTracker.start()
        val geom = container.displayGeometryTracker.refresh()
        container.nativeEngineBridge.initialize(geom.safeWidthPx, geom.safeHeightPx, geom.safeDensityDpi)
        container.profileRepository.activeProfile.value?.let {
            container.nativeEngineBridge.applyProfile(it, container.profileRepository.overlayConfig.value.cursorSpeed)
        }

        overlayController = OverlayWindowController(
            context = this,
            profileRepository = container.profileRepository,
            validator = container.mappingValidator,
            nativeBridge = container.nativeEngineBridge,
            logRepository = container.logRepository,
            displayOverrideManager = container.displayOverrideManager,
            serviceScope = serviceScope,
            isGameInForeground = {
                container.foregroundSessionCoordinator.state.value is
                    com.relicmp.noxora.domain.session.ForegroundSessionState.Active
            },
            onExitRequested = { performCleanExit() }
        )

        observeStates()
        startUsageFallbackLoop()
        acquireWakeLockIfEnabled()
        container.logRepository.log(LogCategory.SETTING, "INFO", "ForegroundService", "Service ongoing aktif")
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val container = RelicApplication.from(this).container
        when (intent?.action) {
            ACTION_EXIT_ALL -> {
                performCleanExit()
                return START_NOT_STICKY
            }
            ACTION_SHOW_OVERLAY_NOW -> {
                forcedPreviewOverlay = true
                container.wirelessAdbManager.setSessionGrab(true, RelicBinaryProtocol.MODE_UI)
                container.nativeEngineBridge.setMode(RelicBinaryProtocol.MODE_UI)
                overlayController?.showOverlay()
                container.foregroundSessionCoordinator.markOverlayAttached()
            }
            ACTION_ARM_FOR_GAME -> {
                forcedPreviewOverlay = false
                val targetPkg = container.profileRepository.activeProfile.value?.packageName.orEmpty()
                if (targetPkg.isNotBlank()) {
                    container.foregroundSessionCoordinator.onGameArmed(targetPkg)
                }
                scheduleDelayedAttach(GAME_ATTACH_DELAY_MS)
            }
            ACTION_HIDE_OVERLAY -> {
                forcedPreviewOverlay = false
                stopGameSession("Permintaan sembunyikan overlay")
            }
            ACTION_RESTORE_DISPLAY -> {
                container.displayOverrideManager.restoreOriginalAsync("Tombol notifikasi Kembalikan Asli")
            }
        }
        return START_STICKY
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) {
            overlayController?.releaseLazyPanelOnLowMemory()
            RelicApplication.from(this).container.logRepository.trimForLowMemory()
        }
    }

    override fun onLowMemory() {
        super.onLowMemory()
        overlayController?.releaseLazyPanelOnLowMemory()
        RelicApplication.from(this).container.logRepository.trimForLowMemory()
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        super.onTaskRemoved(rootIntent)
        RelicApplication.from(this).container.logRepository.log(
            LogCategory.SETTING,
            "INFO",
            "ForegroundService",
            "App di-minimize/task removed; foreground service tetap aktif"
        )
    }

    override fun onDestroy() {
        _isRunning.value = false
        delayedAttachJob?.cancel()
        fallbackMonitorJob?.cancel()
        overlayController?.hideOverlay()
        RelicApplication.from(this).container.displayGeometryTracker.stop()
        RelicApplication.from(this).container.foregroundSessionCoordinator.resetToIdle()
        releaseWakeLock()
        serviceScope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun observeStates() {
        val container = RelicApplication.from(this).container
        serviceScope.launch {
            container.sessionBus.events.collect { event ->
                when (event) {
                    is SessionEvent.GameLaunched -> {
                        forcedPreviewOverlay = false
                        container.foregroundSessionCoordinator.onGameArmed(event.packageName)
                        container.logRepository.log(
                            LogCategory.VIEW,
                            "INFO",
                            "SessionBus",
                            "Game diluncurkan: ${event.packageName} (menunggu stabilisasi foreground)"
                        )
                    }
                    is SessionEvent.ForegroundAppChanged -> {
                        if (forcedPreviewOverlay) return@collect
                        handleForegroundPackage(event.packageName)
                    }
                    SessionEvent.SessionExitRequested -> {
                        performCleanExit()
                    }
                    else -> {}
                }
            }
        }
        serviceScope.launch {
            container.profileRepository.overlayConfig.collectLatest { cfg ->
                overlayController?.applyOverlayConfig(cfg)
                if (cfg.wakeLockEnabled) acquireWakeLockIfEnabled() else releaseWakeLock()
            }
        }
        serviceScope.launch {
            container.profileRepository.activeProfile.collectLatest { profile ->
                if (profile != null) {
                    overlayController?.applyProfileVisualFilter(profile.visualFilter)
                }
            }
        }
        serviceScope.launch {
            container.displayGeometryTracker.geometry.collectLatest { geom ->
                container.nativeEngineBridge.updateDisplayGeometry(geom)
                overlayController?.onDisplayGeometryChanged(geom)
            }
        }
        serviceScope.launch {
            container.displayOverrideManager.uiState.collectLatest { st ->
                overlayController?.onDisplayOverrideStateChanged(st)
            }
        }
        serviceScope.launch {
            container.nativeEngineBridge.telemetry.collectLatest { tel ->
                overlayController?.updateCursorFrame(tel.cursorX, tel.cursorY, tel.cursorVisible)
            }
        }
    }

    private fun handleForegroundPackage(pkg: String) {
        val container = RelicApplication.from(this).container
        val configured = container.profileRepository.profiles.value.map { it.packageName }.toSet()
        when (container.foregroundSessionCoordinator.onForegroundPackageChanged(pkg, configured)) {
            SessionAction.START_GAME_SESSION -> startGameSession(pkg)
            SessionAction.STOP_GAME_SESSION -> stopGameSession("Keluar dari game ke $pkg")
            SessionAction.NONE -> {}
        }
    }

    private fun startGameSession(pkg: String) {
        val container = RelicApplication.from(this).container
        val matchedProfile = container.profileRepository.profiles.value
            .firstOrNull { it.packageName == pkg && it.autoSwitchOnGameForeground }
        if (matchedProfile != null && container.profileRepository.activeProfile.value?.id != matchedProfile.id) {
            container.profileRepository.selectActiveProfile(matchedProfile.id)
            container.nativeEngineBridge.applyProfile(
                matchedProfile,
                container.profileRepository.overlayConfig.value.cursorSpeed
            )
        }
        container.wirelessAdbManager.setSessionGrab(true, RelicBinaryProtocol.MODE_UI)
        container.nativeEngineBridge.setMode(RelicBinaryProtocol.MODE_UI)
        scheduleDelayedAttach(GAME_ATTACH_DELAY_MS)
        container.logRepository.log(
            LogCategory.VIEW,
            "INFO",
            "Session",
            "Sesi game dimulai ($pkg): grab aktif, overlay dijadwalkan +${GAME_ATTACH_DELAY_MS}ms"
        )
    }

    private fun stopGameSession(reason: String) {
        val container = RelicApplication.from(this).container
        delayedAttachJob?.cancel()
        delayedAttachJob = null
        overlayController?.hideOverlay()
        container.wirelessAdbManager.setSessionGrab(false, RelicBinaryProtocol.MODE_UI)
        container.nativeEngineBridge.setMode(RelicBinaryProtocol.MODE_UI)
        container.displayOverrideManager.onGameExited()
        container.foregroundSessionCoordinator.resetToIdle()
        container.logRepository.log(
            LogCategory.VIEW,
            "INFO",
            "Session",
            "Sesi game berhenti ($reason): grab dilepas & seluruh window overlay dilepas"
        )
    }

    private fun startUsageFallbackLoop() {
        val container = RelicApplication.from(this).container
        val usageMonitor = UsageStatsFallbackMonitor(this)
        fallbackMonitorJob = serviceScope.launch(Dispatchers.IO) {
            while (isActive) {
                delay(4000L)
                if (forcedPreviewOverlay || container.permissionManager.isAccessibilityEnabled()) {
                    continue
                }
                if (!container.permissionManager.hasUsageStatsPermission()) {
                    continue
                }
                val pkg = usageMonitor.queryRecentForegroundPackage() ?: continue
                launch(Dispatchers.Main.immediate) {
                    handleForegroundPackage(pkg)
                }
            }
        }
    }

    private fun scheduleDelayedAttach(delayMs: Long) {
        val container = RelicApplication.from(this).container
        delayedAttachJob?.cancel()
        delayedAttachJob = serviceScope.launch {
            delay(delayMs)
            overlayController?.showOverlay()
            container.foregroundSessionCoordinator.markOverlayAttached()
        }
    }

    private fun performCleanExit() {
        val container = RelicApplication.from(this).container
        forcedPreviewOverlay = false
        delayedAttachJob?.cancel()
        delayedAttachJob = null
        overlayController?.hideOverlay()
        container.displayOverrideManager.restoreOriginalAsync("Exit service bersih")
        container.wirelessAdbManager.setSessionGrab(false, RelicBinaryProtocol.MODE_UI)
        container.wirelessAdbManager.stopDaemon()
        container.nativeEngineBridge.shutdown()
        container.foregroundSessionCoordinator.resetToIdle()
        releaseWakeLock()
        _isRunning.value = false
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
        container.logRepository.log(
            LogCategory.SETTING,
            "INFO",
            "ForegroundService",
            "Exit bersih selesai: grab dilepas, uinput dihancurkan, semua window dilepas"
        )
    }

    private fun acquireWakeLockIfEnabled() {
        val container = RelicApplication.from(this).container
        if (!container.profileRepository.overlayConfig.value.wakeLockEnabled) return
        if (wakeLock?.isHeld == true) return
        val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "RelicMousePro::EngineWakeLock").apply {
            setReferenceCounted(false)
            acquire(2 * 60 * 60 * 1000L)
        }
    }

    private fun releaseWakeLock() {
        runCatching {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        }
        wakeLock = null
    }

    private fun startForegroundCompat(notification: Notification) {
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
        } else {
            0
        }
        ServiceCompat.startForeground(this, NOTIF_ID, notification, type)
    }

    private fun createNotificationChannel() {
        val mgr = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.notif_channel_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            setShowBadge(false)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }
        mgr.createNotificationChannel(channel)
    }

    private fun buildOngoingNotification(): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            100,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val exitIntent = PendingIntent.getService(
            this,
            101,
            Intent(this, RelicForegroundService::class.java).setAction(ACTION_EXIT_ALL),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val restoreDisplayIntent = PendingIntent.getService(
            this,
            102,
            Intent(this, RelicForegroundService::class.java).setAction(ACTION_RESTORE_DISPLAY),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_gamepad)
            .setContentTitle(getString(R.string.notif_title))
            .setContentText(getString(R.string.notif_content))
            .setOngoing(true)
            .setAutoCancel(false)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setContentIntent(openIntent)
            .addAction(R.drawable.ic_nav_settings, getString(R.string.notif_action_restore_display), restoreDisplayIntent)
            .addAction(R.drawable.ic_exit, getString(R.string.notif_action_exit), exitIntent)
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "relic_mouse_pro_engine_channel"
        private const val NOTIF_ID = 4101
        private const val GAME_ATTACH_DELAY_MS = 1400L
        const val ACTION_START = "com.relicmp.noxora.action.START"
        const val ACTION_SHOW_OVERLAY_NOW = "com.relicmp.noxora.action.SHOW_OVERLAY_NOW"
        const val ACTION_ARM_FOR_GAME = "com.relicmp.noxora.action.ARM_FOR_GAME"
        const val ACTION_HIDE_OVERLAY = "com.relicmp.noxora.action.HIDE_OVERLAY"
        const val ACTION_RESTORE_DISPLAY = "com.relicmp.noxora.action.RESTORE_DISPLAY"
        const val ACTION_EXIT_ALL = "com.relicmp.noxora.action.EXIT_ALL"

        private val _isRunning = MutableStateFlow(false)
        val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

        fun startService(context: Context, action: String = ACTION_START) {
            val intent = Intent(context.applicationContext, RelicForegroundService::class.java).setAction(action)
            context.applicationContext.startForegroundService(intent)
        }

        fun exitAll(context: Context) {
            if (_isRunning.value) {
                val intent = Intent(context.applicationContext, RelicForegroundService::class.java).setAction(ACTION_EXIT_ALL)
                context.applicationContext.startService(intent)
            }
        }
    }
}
