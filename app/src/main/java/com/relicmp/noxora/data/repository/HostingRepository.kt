package com.relicmp.noxora.data.repository

import com.relicmp.noxora.core.daemon.AdbPairingNotifier
import com.relicmp.noxora.core.daemon.ConnectionManager
import com.relicmp.noxora.core.daemon.ConnectionPhase
import com.relicmp.noxora.core.daemon.DaemonDiagnostics
import com.relicmp.noxora.core.daemon.DaemonState
import com.relicmp.noxora.core.daemon.WirelessAdbManager
import com.relicmp.noxora.data.model.LogCategory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

data class HostingStatus(
    val daemonState: DaemonState = DaemonState.Stopped,
    val connectionPhase: ConnectionPhase = ConnectionPhase.DISCONNECTED,
    val phaseMessage: String = "Terputus — aktifkan Pair via Notifikasi untuk Wireless Debugging.",
    val diagnostics: DaemonDiagnostics = DaemonDiagnostics(),
    val pairingNotificationActive: Boolean = false,
    val pairingHost: String = "127.0.0.1",
    val pairingPort: Int = 0,
    val connectHost: String = "127.0.0.1",
    val connectPort: Int = 0,
    val lastNotificationMessage: String = "Terputus — aktifkan Pair via Notifikasi untuk Wireless Debugging."
)

class HostingRepository(
    private val wirelessAdbManager: WirelessAdbManager,
    private val connectionManager: ConnectionManager,
    private val adbPairingNotifier: AdbPairingNotifier,
    private val logRepository: LogRepository
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _status = MutableStateFlow(HostingStatus())
    val status: StateFlow<HostingStatus> = _status.asStateFlow()

    init {
        scope.launch {
            wirelessAdbManager.endpoints.collectLatest { ep ->
                val cur = _status.value
                _status.value = cur.copy(
                    pairingHost = ep.pairingHost,
                    pairingPort = ep.pairingPort,
                    connectHost = ep.connectHost,
                    connectPort = ep.connectPort
                )
                if (cur.pairingNotificationActive && ep.pairingPort > 0) {
                    adbPairingNotifier.showPairingPrompt(ep.pairingHost, ep.pairingPort)
                }
            }
        }
        scope.launch {
            wirelessAdbManager.state.collectLatest { st ->
                val cur = _status.value
                _status.value = cur.copy(daemonState = st)
                if (cur.pairingNotificationActive) {
                    when (st) {
                        is DaemonState.Paired -> adbPairingNotifier.showPairingSuccess(st.host, st.connectPort)
                        is DaemonState.Error -> adbPairingNotifier.showPairingFailure(cur.pairingHost, cur.pairingPort, st.message)
                        is DaemonState.Running -> {
                            adbPairingNotifier.showPairingPrompt(
                                st.host,
                                st.port,
                                "Daemon aktif (${st.host}:${st.port}, proto v${st.protocolVersion})."
                            )
                        }
                        else -> {}
                    }
                }
            }
        }
        scope.launch {
            connectionManager.phase.collectLatest { phase ->
                _status.value = _status.value.copy(connectionPhase = phase)
            }
        }
        scope.launch {
            connectionManager.phaseMessage.collectLatest { msg ->
                _status.value = _status.value.copy(phaseMessage = msg)
            }
        }
        scope.launch {
            connectionManager.diagnostics.collectLatest { diag ->
                _status.value = _status.value.copy(diagnostics = diag)
            }
        }
    }

    fun startPairingViaNotification() {
        wirelessAdbManager.startMdnsDiscovery()
        val ep = wirelessAdbManager.endpoints.value
        _status.value = _status.value.copy(
            pairingNotificationActive = true,
            lastNotificationMessage = "Notifikasi pairing ADB aktif. Masukkan kode 6 digit langsung lewat notifikasi."
        )
        adbPairingNotifier.showPairingPrompt(ep.pairingHost, ep.pairingPort)
        logRepository.log(LogCategory.SETTING, "INFO", "HostingRepo", "Pairing ADB via notifikasi diaktifkan")
    }

    fun handleNotificationPairingReply(host: String, fallbackPort: Int, rawInput: String) {
        val parts = rawInput.split(':').map { it.trim() }.filter { it.isNotEmpty() }
        val resolvedPort: Int
        val code: String
        if (parts.size == 2) {
            resolvedPort = parts[0].toIntOrNull() ?: fallbackPort
            code = parts[1]
        } else {
            resolvedPort = fallbackPort
            code = rawInput.trim()
        }
        if (code.length != 6 || code.any { !it.isDigit() }) {
            val err = "Kode harus 6 digit (atau format port:kode)."
            _status.value = _status.value.copy(lastNotificationMessage = err)
            adbPairingNotifier.showPairingFailure(host, resolvedPort, err)
            return
        }
        if (resolvedPort !in 1..65535) {
            val err = "Port pairing belum terdeteksi. Balas dengan format port:kode."
            _status.value = _status.value.copy(lastNotificationMessage = err)
            adbPairingNotifier.showPairingFailure(host, 0, err)
            return
        }
        _status.value = _status.value.copy(
            pairingHost = host,
            pairingPort = resolvedPort,
            lastNotificationMessage = "Memproses pairing ADB pada $host:$resolvedPort via notifikasi…"
        )
        adbPairingNotifier.showPairingPrompt(host, resolvedPort, "Memproses pairing pada $host:$resolvedPort…")
        wirelessAdbManager.pairDevice(host, resolvedPort, code)
    }

    fun connectFromNotification() {
        val ep = wirelessAdbManager.endpoints.value
        wirelessAdbManager.startDaemon(ep.connectHost, ep.connectPort)
        logRepository.log(LogCategory.SETTING, "INFO", "HostingRepo", "Koneksi ADB dimulai dari notifikasi")
    }

    fun stopPairingNotification() {
        wirelessAdbManager.stopMdnsDiscovery()
        adbPairingNotifier.dismiss()
        _status.value = _status.value.copy(
            pairingNotificationActive = false,
            lastNotificationMessage = "Notifikasi pairing ditutup."
        )
    }
}
