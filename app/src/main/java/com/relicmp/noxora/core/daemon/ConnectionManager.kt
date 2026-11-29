package com.relicmp.noxora.core.daemon

import com.relicmp.noxora.core.nativeengine.NativeEngineBridge
import com.relicmp.noxora.data.model.LogCategory
import com.relicmp.noxora.data.repository.LogRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class ConnectionPhase {
    DISCONNECTED,
    PAIRING,
    CONNECTING,
    ACTIVE,
    ERROR
}

data class DaemonDiagnostics(
    val detectedDevices: Int = 0,
    val grabbedDevices: Int = 0,
    val grabActive: Boolean = false,
    val eventsPerSec: Int = 0,
    val ringLatencyUs: Int = 0,
    val inputLatencyUs: Long = 0L,
    val sharedRingsAttached: Boolean = false,
    val lastTestInjectSummary: String = ""
)

sealed interface TestInjectResult {
    data class Success(val xAbs: Int, val yAbs: Int, val viaSharedRing: Boolean) : TestInjectResult
    data class Rejected(val reason: String) : TestInjectResult
}

class ConnectionManager(
    private val wirelessAdbManager: WirelessAdbManager,
    private val nativeEngineBridge: NativeEngineBridge,
    private val adbTlsCrypto: AdbTlsCrypto,
    private val logRepository: LogRepository
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _phase = MutableStateFlow(ConnectionPhase.DISCONNECTED)
    val phase: StateFlow<ConnectionPhase> = _phase.asStateFlow()

    private val _phaseMessage = MutableStateFlow(
        "Terputus — aktifkan Wireless Debugging lalu jalankan daemon."
    )
    val phaseMessage: StateFlow<String> = _phaseMessage.asStateFlow()

    private val _diagnostics = MutableStateFlow(DaemonDiagnostics())
    val diagnostics: StateFlow<DaemonDiagnostics> = _diagnostics.asStateFlow()

    init {
        scope.launch {
            wirelessAdbManager.state.collectLatest { st ->
                when (st) {
                    DaemonState.Stopped -> {
                        _phase.value = ConnectionPhase.DISCONNECTED
                        _phaseMessage.value = "Terputus — aktifkan Pair via Notifikasi / Wireless Debugging."
                        _diagnostics.value = _diagnostics.value.copy(
                            detectedDevices = 0,
                            grabbedDevices = 0,
                            grabActive = false,
                            eventsPerSec = 0,
                            ringLatencyUs = 0,
                            sharedRingsAttached = false
                        )
                    }
                    DaemonState.Discovering -> {
                        _phase.value = ConnectionPhase.PAIRING
                        _phaseMessage.value = "Pairing — memindai layanan mDNS Wireless Debugging…"
                    }
                    is DaemonState.Pairing -> {
                        _phase.value = ConnectionPhase.PAIRING
                        _phaseMessage.value = "Pairing — memverifikasi TLSv1.3 ke ${st.host}:${st.port}…"
                    }
                    is DaemonState.Paired -> {
                        _phase.value = ConnectionPhase.CONNECTING
                        _phaseMessage.value = "Menyambung — pairing siap (${st.host}), jalankan Start untuk daemon."
                    }
                    is DaemonState.Connecting -> {
                        _phase.value = ConnectionPhase.CONNECTING
                        _phaseMessage.value = "Menyambung — ${st.detail}"
                    }
                    is DaemonState.Running -> {
                        if (st.socketConnected) {
                            _phase.value = ConnectionPhase.ACTIVE
                            _phaseMessage.value =
                                "Aktif — Proto v${st.protocolVersion} • Heartbeat #${st.heartbeatCount} • Token ${wirelessAdbManager.sessionAuthTokenHex()}"
                        } else {
                            _phase.value = ConnectionPhase.CONNECTING
                            _phaseMessage.value = "Menyambung — menunggu handshake daemon…"
                        }
                    }
                    is DaemonState.Recovering -> {
                        _phase.value = ConnectionPhase.CONNECTING
                        _phaseMessage.value = "Menyambung ulang (#${st.attempt}): ${st.reason}"
                    }
                    is DaemonState.Error -> {
                        _phase.value = ConnectionPhase.ERROR
                        _phaseMessage.value = "Error — ${st.message}"
                    }
                }
            }
        }
        scope.launch {
            wirelessAdbManager.daemonTelemetry.collectLatest { tel ->
                if (tel != null) {
                    _diagnostics.value = _diagnostics.value.copy(
                        detectedDevices = tel.detectedDevices,
                        grabbedDevices = tel.grabbedDevices,
                        grabActive = tel.grabActive,
                        eventsPerSec = tel.eventsPerSec,
                        ringLatencyUs = tel.ringLatencyUs,
                        inputLatencyUs = tel.inputLatencyUs
                    )
                }
            }
        }
        scope.launch {
            wirelessAdbManager.sharedRingsAttached.collectLatest { attached ->
                _diagnostics.value = _diagnostics.value.copy(sharedRingsAttached = attached)
            }
        }
        scope.launch {
            nativeEngineBridge.telemetry.collectLatest { nativeTel ->
                val cur = _diagnostics.value
                _diagnostics.value = cur.copy(
                    inputLatencyUs = if (nativeTel.inputLatencyUs > 0L) nativeTel.inputLatencyUs else cur.inputLatencyUs,
                    ringLatencyUs = if (nativeTel.ringLatencyUs > 0) nativeTel.ringLatencyUs else cur.ringLatencyUs,
                    eventsPerSec = if (nativeTel.eventsPerSec > 0) nativeTel.eventsPerSec else cur.eventsPerSec,
                    sharedRingsAttached = cur.sharedRingsAttached || nativeTel.sharedRingsAttached
                )
            }
        }
    }

    fun buildAbiDeployCommand(): String = wirelessAdbManager.buildShellLaunchCommand()

    fun keyFingerprint(): String = runCatching { adbTlsCrypto.publicKeyFingerprint() }.getOrDefault("RSA-2048")

    suspend fun runTestInjection(screenWidth: Int, screenHeight: Int): TestInjectResult = withContext(Dispatchers.IO) {
        val xAbs = (screenWidth.coerceAtLeast(320)) / 2
        val yAbs = (screenHeight.coerceAtLeast(240)) / 2
        if (!wirelessAdbManager.isSocketConnected()) {
            val reason = "Daemon belum terhubung. Mulai daemon lewat Wireless Debugging terlebih dahulu."
            _diagnostics.value = _diagnostics.value.copy(lastTestInjectSummary = "Ditolak: $reason")
            logRepository.log(LogCategory.INPUT, "WARN", "TestInject", reason)
            return@withContext TestInjectResult.Rejected(reason)
        }
        val viaShm = if (_diagnostics.value.sharedRingsAttached) {
            nativeEngineBridge.injectTestTap(xAbs, yAbs)
        } else {
            false
        }
        val ok = viaShm || wirelessAdbManager.sendTestInject(xAbs, yAbs)
        if (ok) {
            val channel = if (viaShm) "SHM Ring -> uinput" else "IPC Socket -> uinput"
            val summary = "Tap ($xAbs, $yAbs) berhasil dikirim lewat $channel."
            _diagnostics.value = _diagnostics.value.copy(lastTestInjectSummary = summary)
            logRepository.log(LogCategory.INPUT, "INFO", "TestInject", summary)
            TestInjectResult.Success(xAbs, yAbs, viaShm)
        } else {
            val reason = "Perintah injeksi gagal diterima daemon atau uinput belum siap."
            _diagnostics.value = _diagnostics.value.copy(lastTestInjectSummary = "Gagal: $reason")
            logRepository.log(LogCategory.INPUT, "WARN", "TestInject", reason)
            TestInjectResult.Rejected(reason)
        }
    }
}
