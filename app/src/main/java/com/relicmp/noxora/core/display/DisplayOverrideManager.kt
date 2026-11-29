package com.relicmp.noxora.core.display

import com.relicmp.noxora.core.daemon.DaemonState
import com.relicmp.noxora.core.daemon.WirelessAdbManager
import com.relicmp.noxora.data.model.GameProfileData
import com.relicmp.noxora.data.model.LogCategory
import com.relicmp.noxora.data.repository.LogRepository
import com.relicmp.noxora.data.store.AppPreferencesDataStore
import com.relicmp.noxora.domain.display.DisplayBackupState
import com.relicmp.noxora.domain.display.DisplayGeometryTracker
import com.relicmp.noxora.domain.display.DisplayPresetId
import com.relicmp.noxora.domain.display.DisplaySafetyValidator
import com.relicmp.noxora.domain.display.DisplayValidationResult
import com.relicmp.noxora.domain.protocol.RelicBinaryProtocol
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

interface DisplayDaemonTransport {
    fun isConnected(): Boolean
    fun applyDisplay(
        width: Int,
        height: Int,
        density: Int,
        confirmTimeoutSec: Int
    ): RelicBinaryProtocol.DisplayStatusPacket?

    fun confirmDisplay(): RelicBinaryProtocol.DisplayStatusPacket?
    fun restoreDisplay(): RelicBinaryProtocol.DisplayStatusPacket?
    fun queryDisplayStatus(): RelicBinaryProtocol.DisplayStatusPacket?
}

class WirelessDisplayDaemonTransport(
    private val wirelessAdbManager: WirelessAdbManager
) : DisplayDaemonTransport {
    override fun isConnected(): Boolean = wirelessAdbManager.isSocketConnected()

    override fun applyDisplay(
        width: Int,
        height: Int,
        density: Int,
        confirmTimeoutSec: Int
    ): RelicBinaryProtocol.DisplayStatusPacket? {
        return wirelessAdbManager.sendDisplayApply(width, height, density, confirmTimeoutSec)
    }

    override fun confirmDisplay(): RelicBinaryProtocol.DisplayStatusPacket? {
        return wirelessAdbManager.sendDisplayConfirm()
    }

    override fun restoreDisplay(): RelicBinaryProtocol.DisplayStatusPacket? {
        return wirelessAdbManager.sendDisplayRestore()
    }

    override fun queryDisplayStatus(): RelicBinaryProtocol.DisplayStatusPacket? {
        return wirelessAdbManager.queryDisplayStatus()
    }
}

data class DisplayOverrideUiState(
    val originalWidth: Int = 1080,
    val originalHeight: Int = 2400,
    val originalDensity: Int = 440,
    val activeWidth: Int = 1080,
    val activeHeight: Int = 2400,
    val activeDensity: Int = 440,
    val smallestWidthDp: Float = 392.7f,
    val isOverridden: Boolean = false,
    val restoreOnGameExit: Boolean = true,
    val pendingConfirmSeconds: Int = 0,
    val daemonConnected: Boolean = false,
    val statusMessage: String = "Layar dalam konfigurasi asli perangkat.",
    val errorMessage: String? = null
)

class DisplayOverrideManager(
    private val transport: DisplayDaemonTransport,
    private val preferencesDataStore: AppPreferencesDataStore,
    private val geometryTracker: DisplayGeometryTracker,
    private val logRepository: LogRepository,
    private val wirelessAdbManager: WirelessAdbManager? = null
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val moshi = Moshi.Builder().addLast(KotlinJsonAdapterFactory()).build()
    private val backupAdapter = moshi.adapter(DisplayBackupState::class.java)

    private val _uiState = MutableStateFlow(initialUiState())
    val uiState: StateFlow<DisplayOverrideUiState> = _uiState.asStateFlow()

    private var backupState: DisplayBackupState = DisplayBackupState()
    private var confirmCountdownJob: Job? = null

    init {
        scope.launch {
            loadBackupAndRecover()
        }
        wirelessAdbManager?.let { adb ->
            scope.launch {
                adb.state.collectLatest { st ->
                    val connected = st is DaemonState.Running && st.socketConnected
                    _uiState.value = _uiState.value.copy(daemonConnected = connected)
                    if (connected) {
                        syncFromDaemonAndRecoverIfDirty()
                    }
                }
            }
        }
    }

    private fun initialUiState(): DisplayOverrideUiState {
        val g = geometryTracker.geometry.value
        val sw = DisplaySafetyValidator.computeSmallestWidthDp(g.safeWidthPx, g.safeHeightPx, g.safeDensityDpi)
        return DisplayOverrideUiState(
            originalWidth = g.safeWidthPx,
            originalHeight = g.safeHeightPx,
            originalDensity = g.safeDensityDpi,
            activeWidth = g.safeWidthPx,
            activeHeight = g.safeHeightPx,
            activeDensity = g.safeDensityDpi,
            smallestWidthDp = sw,
            daemonConnected = transport.isConnected()
        )
    }

    suspend fun loadBackupAndRecover() {
        val savedJson = runCatching { preferencesDataStore.displayBackupJsonFlow.first() }.getOrNull()
        val parsed = savedJson?.let { runCatching { backupAdapter.fromJson(it) }.getOrNull() }
        val g = geometryTracker.refresh()
        backupState = parsed ?: DisplayBackupState(
            dirty = false,
            originalWidth = g.safeWidthPx,
            originalHeight = g.safeHeightPx,
            originalDensity = g.safeDensityDpi,
            activeWidth = g.safeWidthPx,
            activeHeight = g.safeHeightPx,
            activeDensity = g.safeDensityDpi,
            restoreOnGameExit = true
        )
        val origW = if (backupState.originalWidth > 0) backupState.originalWidth else g.safeWidthPx
        val origH = if (backupState.originalHeight > 0) backupState.originalHeight else g.safeHeightPx
        val origD = if (backupState.originalDensity > 0) backupState.originalDensity else g.safeDensityDpi
        val actW = if (backupState.activeWidth > 0) backupState.activeWidth else origW
        val actH = if (backupState.activeHeight > 0) backupState.activeHeight else origH
        val actD = if (backupState.activeDensity > 0) backupState.activeDensity else origD
        _uiState.value = _uiState.value.copy(
            originalWidth = origW,
            originalHeight = origH,
            originalDensity = origD,
            activeWidth = actW,
            activeHeight = actH,
            activeDensity = actD,
            smallestWidthDp = DisplaySafetyValidator.computeSmallestWidthDp(actW, actH, actD),
            isOverridden = backupState.dirty,
            restoreOnGameExit = backupState.restoreOnGameExit,
            daemonConnected = transport.isConnected()
        )
        if (backupState.dirty && transport.isConnected()) {
            restoreOriginal("Pemulihan otomatis dari status dirty pasca restart/crash")
        }
    }

    suspend fun syncFromDaemonAndRecoverIfDirty() = withContext(Dispatchers.IO) {
        if (!transport.isConnected()) return@withContext
        if (backupState.dirty) {
            restoreOriginal("Pemulihan otomatis saat daemon tersambung kembali")
            return@withContext
        }
        val status = transport.queryDisplayStatus() ?: return@withContext
        applyDaemonStatusPacket(status, "Status layar disinkronkan dari daemon.")
    }

    fun setRestoreOnGameExit(enabled: Boolean) {
        backupState = backupState.copy(restoreOnGameExit = enabled)
        _uiState.value = _uiState.value.copy(restoreOnGameExit = enabled)
        scope.launch { persistBackup(backupState) }
        logRepository.log(
            LogCategory.SETTING,
            "INFO",
            "DisplayOverride",
            "Kembalikan layar saat game keluar: ${if (enabled) "AKTIF" else "MATI"}"
        )
    }

    suspend fun applyPreset(
        preset: DisplayPresetId,
        customWidth: Int,
        customHeight: Int,
        densityDpi: Int,
        confirmTimeoutSec: Int = DEFAULT_CONFIRM_TIMEOUT_SEC
    ): Boolean = withContext(Dispatchers.IO) {
        val current = _uiState.value
        val (targetW, targetH) = when (preset) {
            DisplayPresetId.ORIGINAL -> 0 to 0
            DisplayPresetId.CUSTOM -> customWidth to customHeight
            else -> DisplaySafetyValidator.computePresetDimensions(
                current.originalWidth,
                current.originalHeight,
                preset
            )
        }
        applyOverride(targetW, targetH, densityDpi, confirmTimeoutSec)
    }

    suspend fun applyOverride(
        reqWidth: Int,
        reqHeight: Int,
        reqDensity: Int,
        confirmTimeoutSec: Int = DEFAULT_CONFIRM_TIMEOUT_SEC
    ): Boolean = withContext(Dispatchers.IO) {
        val current = _uiState.value
        val validation = DisplaySafetyValidator.validate(
            physWidth = current.originalWidth,
            physHeight = current.originalHeight,
            physDensity = current.originalDensity,
            reqWidth = reqWidth,
            reqHeight = reqHeight,
            reqDensity = reqDensity
        )
        if (validation is DisplayValidationResult.Invalid) {
            _uiState.value = current.copy(errorMessage = validation.reason)
            logRepository.log(LogCategory.SETTING, "WARN", "DisplayOverride", "Validasi ditolak: ${validation.reason}")
            return@withContext false
        }
        val valid = validation as DisplayValidationResult.Valid

        if (!transport.isConnected()) {
            val msg = "Daemon belum terhubung — aktifkan Wireless Debugging & Start daemon agar wm size/density dapat dijalankan."
            _uiState.value = current.copy(daemonConnected = false, errorMessage = msg)
            logRepository.log(LogCategory.DAEMON, "WARN", "DisplayOverride", msg)
            return@withContext false
        }

        val isResetAll = valid.width == current.originalWidth &&
            valid.height == current.originalHeight &&
            valid.density == current.originalDensity

        backupState = backupState.copy(
            dirty = !isResetAll,
            originalWidth = current.originalWidth,
            originalHeight = current.originalHeight,
            originalDensity = current.originalDensity,
            activeWidth = valid.width,
            activeHeight = valid.height,
            activeDensity = valid.density
        )
        persistBackup(backupState)

        val reply = transport.applyDisplay(reqWidth, reqHeight, reqDensity, confirmTimeoutSec)
        if (reply == null) {
            val msg = "Daemon tidak merespons perintah ubah layar."
            _uiState.value = current.copy(errorMessage = msg)
            logRepository.log(LogCategory.DAEMON, "ERROR", "DisplayOverride", msg)
            return@withContext false
        }
        if (reply.statusCode == STATUS_VALIDATION_REJECTED) {
            val msg = "Daemon menolak konfigurasi layar di luar batas aman perangkat."
            _uiState.value = current.copy(errorMessage = msg)
            logRepository.log(LogCategory.DAEMON, "WARN", "DisplayOverride", msg)
            return@withContext false
        }
        if (reply.statusCode == STATUS_EXEC_FAILED) {
            backupState = backupState.copy(dirty = false)
            persistBackup(backupState)
            val msg = "Perintah wm gagal dieksekusi di perangkat ini; layar dikembalikan asli."
            _uiState.value = current.copy(isOverridden = false, errorMessage = msg)
            logRepository.log(LogCategory.DAEMON, "ERROR", "DisplayOverride", msg)
            return@withContext false
        }

        applyDaemonStatusPacket(
            reply,
            if (reply.pendingConfirm) {
                "Perubahan diterapkan — konfirmasi dalam ${reply.remainingSec} dtk atau daemon akan mengembalikan otomatis."
            } else {
                "Layar dikembalikan ke konfigurasi asli."
            }
        )
        geometryTracker.refresh()
        if (reply.pendingConfirm) {
            startConfirmCountdown(reply.remainingSec.coerceIn(1, 20))
        } else {
            cancelConfirmCountdown()
        }
        logRepository.log(
            LogCategory.DAEMON,
            "INFO",
            "DisplayOverride",
            "wm apply: ${valid.width}x${valid.height} @ ${valid.density}dpi (sw=${"%.0f".format(valid.smallestWidthDp)}dp)"
        )
        true
    }

    suspend fun confirmOverride(): Boolean = withContext(Dispatchers.IO) {
        cancelConfirmCountdown()
        if (!transport.isConnected()) return@withContext false
        val reply = transport.confirmDisplay() ?: return@withContext false
        applyDaemonStatusPacket(reply, "Perubahan layar dikonfirmasi dan aktif.")
        logRepository.log(LogCategory.SETTING, "INFO", "DisplayOverride", "Pengguna mengonfirmasi perubahan layar")
        true
    }

    suspend fun restoreOriginal(reason: String = "Permintaan pengguna"): Boolean = withContext(Dispatchers.IO) {
        cancelConfirmCountdown()
        val current = _uiState.value
        val reply = if (transport.isConnected()) transport.restoreDisplay() else null
        backupState = backupState.copy(
            dirty = false,
            activeWidth = current.originalWidth,
            activeHeight = current.originalHeight,
            activeDensity = current.originalDensity
        )
        persistBackup(backupState)
        if (reply != null) {
            applyDaemonStatusPacket(reply, "Layar dikembalikan asli ($reason).")
        } else {
            val g = geometryTracker.refresh()
            val w = current.originalWidth.takeIf { it > 0 } ?: g.safeWidthPx
            val h = current.originalHeight.takeIf { it > 0 } ?: g.safeHeightPx
            val d = current.originalDensity.takeIf { it > 0 } ?: g.safeDensityDpi
            _uiState.value = current.copy(
                activeWidth = w,
                activeHeight = h,
                activeDensity = d,
                smallestWidthDp = DisplaySafetyValidator.computeSmallestWidthDp(w, h, d),
                isOverridden = false,
                pendingConfirmSeconds = 0,
                statusMessage = if (transport.isConnected()) {
                    "Layar dikembalikan asli ($reason)."
                } else {
                    "Status backup dibersihkan; hubungkan daemon jika override sistem masih tersisa."
                },
                errorMessage = null
            )
        }
        geometryTracker.refresh()
        logRepository.log(LogCategory.DAEMON, "INFO", "DisplayOverride", "wm reset: $reason")
        reply != null
    }

    fun restoreOriginalAsync(reason: String = "Permintaan pengguna") {
        scope.launch { restoreOriginal(reason) }
    }

    fun onGameExited() {
        val st = _uiState.value
        if (st.restoreOnGameExit && (st.isOverridden || backupState.dirty || st.pendingConfirmSeconds > 0)) {
            scope.launch {
                restoreOriginal("Game keluar dari foreground")
            }
        }
    }

    suspend fun applyProfilePresetForLaunch(profile: GameProfileData): Boolean {
        val presetCfg = profile.displayPreset
        if (!presetCfg.applyOnLaunch) return false
        val preset = DisplayPresetId.fromId(presetCfg.presetId)
        if (preset == DisplayPresetId.ORIGINAL && presetCfg.densityDpi <= 0) return false
        return applyPreset(
            preset = preset,
            customWidth = presetCfg.customWidth,
            customHeight = presetCfg.customHeight,
            densityDpi = presetCfg.densityDpi,
            confirmTimeoutSec = DEFAULT_CONFIRM_TIMEOUT_SEC
        )
    }

    private fun startConfirmCountdown(seconds: Int) {
        cancelConfirmCountdown()
        confirmCountdownJob = scope.launch {
            var remaining = seconds
            while (isActive && remaining > 0) {
                _uiState.value = _uiState.value.copy(
                    pendingConfirmSeconds = remaining,
                    statusMessage = "Pertahankan perubahan layar? Kembali otomatis dalam $remaining dtk."
                )
                delay(1000L)
                remaining--
            }
            if (isActive && _uiState.value.pendingConfirmSeconds > 0) {
                val polled = transport.queryDisplayStatus()
                if (polled != null) {
                    applyDaemonStatusPacket(
                        polled,
                        if (polled.statusCode == STATUS_REVERTED_TIMEOUT) {
                            "Waktu konfirmasi habis — daemon mengembalikan layar asli otomatis."
                        } else {
                            "Layar dikembalikan asli otomatis."
                        }
                    )
                } else {
                    _uiState.value = _uiState.value.copy(
                        pendingConfirmSeconds = 0,
                        isOverridden = false,
                        statusMessage = "Timer konfirmasi berakhir — layar dikembalikan asli."
                    )
                }
                geometryTracker.refresh()
            }
        }
    }

    private fun cancelConfirmCountdown() {
        confirmCountdownJob?.cancel()
        confirmCountdownJob = null
    }

    private suspend fun applyDaemonStatusPacket(
        pkt: RelicBinaryProtocol.DisplayStatusPacket,
        message: String
    ) {
        val origW = pkt.physWidth.takeIf { it > 0 } ?: _uiState.value.originalWidth
        val origH = pkt.physHeight.takeIf { it > 0 } ?: _uiState.value.originalHeight
        val origD = pkt.physDensity.takeIf { it > 0 } ?: _uiState.value.originalDensity
        val actW = pkt.activeWidth.takeIf { it > 0 } ?: origW
        val actH = pkt.activeHeight.takeIf { it > 0 } ?: origH
        val actD = pkt.activeDensity.takeIf { it > 0 } ?: origD
        backupState = backupState.copy(
            dirty = pkt.dirty,
            originalWidth = origW,
            originalHeight = origH,
            originalDensity = origD,
            activeWidth = actW,
            activeHeight = actH,
            activeDensity = actD
        )
        persistBackup(backupState)
        _uiState.value = _uiState.value.copy(
            originalWidth = origW,
            originalHeight = origH,
            originalDensity = origD,
            activeWidth = actW,
            activeHeight = actH,
            activeDensity = actD,
            smallestWidthDp = DisplaySafetyValidator.computeSmallestWidthDp(actW, actH, actD),
            isOverridden = pkt.dirty,
            pendingConfirmSeconds = if (pkt.pendingConfirm) pkt.remainingSec else 0,
            daemonConnected = transport.isConnected(),
            statusMessage = message,
            errorMessage = null
        )
    }

    private suspend fun persistBackup(state: DisplayBackupState) {
        runCatching {
            preferencesDataStore.setDisplayBackupJson(backupAdapter.toJson(state))
        }
    }

    companion object {
        const val DEFAULT_CONFIRM_TIMEOUT_SEC: Int = 10
        const val STATUS_OK: Int = 0
        const val STATUS_REVERTED_TIMEOUT: Int = 1
        const val STATUS_VALIDATION_REJECTED: Int = 2
        const val STATUS_EXEC_FAILED: Int = 3
    }
}
