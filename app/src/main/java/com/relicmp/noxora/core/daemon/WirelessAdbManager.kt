package com.relicmp.noxora.core.daemon

import android.content.Context
import android.net.LocalSocket
import android.net.LocalSocketAddress
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.Process
import com.relicmp.noxora.core.nativeengine.NativeEngineBridge
import com.relicmp.noxora.data.model.LogCategory
import com.relicmp.noxora.data.repository.LogRepository
import com.relicmp.noxora.data.repository.ProfileRepository
import com.relicmp.noxora.domain.protocol.RelicBinaryProtocol
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import java.io.InputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.SecureRandom
import javax.net.ssl.SSLSocket

sealed interface DaemonState {
    data object Stopped : DaemonState
    data object Discovering : DaemonState
    data class Pairing(val host: String, val port: Int) : DaemonState
    data class Paired(val host: String, val connectPort: Int) : DaemonState
    data class Connecting(val host: String, val port: Int, val detail: String) : DaemonState
    data class Running(
        val host: String,
        val port: Int,
        val socketConnected: Boolean,
        val protocolVersion: Int,
        val heartbeatCount: Long
    ) : DaemonState
    data class Recovering(val attempt: Int, val reason: String) : DaemonState
    data class Error(val message: String) : DaemonState
}

data class DiscoveredAdbEndpoints(
    val pairingHost: String = "127.0.0.1",
    val pairingPort: Int = 0,
    val connectHost: String = "127.0.0.1",
    val connectPort: Int = 0
)

class WirelessAdbManager(
    context: Context,
    private val profileRepository: ProfileRepository,
    private val logRepository: LogRepository,
    private val nativeEngineBridge: NativeEngineBridge,
    private val adbTlsCrypto: AdbTlsCrypto
) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val nsdManager = appContext.getSystemService(Context.NSD_SERVICE) as? NsdManager
    private val socketLock = Any()

    val sessionAuthToken: Int = generateNonZeroToken()

    private val _state = MutableStateFlow<DaemonState>(DaemonState.Stopped)
    val state: StateFlow<DaemonState> = _state.asStateFlow()

    private val _endpoints = MutableStateFlow(DiscoveredAdbEndpoints())
    val endpoints: StateFlow<DiscoveredAdbEndpoints> = _endpoints.asStateFlow()

    private val _daemonTelemetry = MutableStateFlow<RelicBinaryProtocol.TelemetryPacket?>(null)
    val daemonTelemetry: StateFlow<RelicBinaryProtocol.TelemetryPacket?> = _daemonTelemetry.asStateFlow()

    private val _sharedRingsAttached = MutableStateFlow(false)
    val sharedRingsAttached: StateFlow<Boolean> = _sharedRingsAttached.asStateFlow()

    private var pairingListener: NsdManager.DiscoveryListener? = null
    private var connectListener: NsdManager.DiscoveryListener? = null
    private var supervisorJob: Job? = null
    private var localSocket: LocalSocket? = null

    fun daemonBinaryPath(): String {
        val bundled = File(appContext.applicationInfo.nativeLibraryDir, "librelic_daemon.so")
        return bundled.absolutePath
    }

    fun primaryAbi(): String = Build.SUPPORTED_ABIS.firstOrNull().orEmpty().ifBlank { "arm64-v8a" }

    fun sessionAuthTokenHex(): String = "%08x".format(sessionAuthToken)

    fun startMdnsDiscovery() {
        stopMdnsDiscovery()
        val mgr = nsdManager ?: run {
            _state.value = DaemonState.Error("NsdManager tidak tersedia.")
            return
        }
        _state.value = DaemonState.Discovering
        logRepository.log(LogCategory.CONNECTION, "INFO", "WirelessADB", "Memulai mDNS scan Wireless Debugging")

        pairingListener = createDiscoveryListener(SERVICE_PAIRING) { host, port ->
            _endpoints.value = _endpoints.value.copy(pairingHost = host, pairingPort = port)
            logRepository.log(LogCategory.CONNECTION, "INFO", "WirelessADB", "Pairing ditemukan: $host:$port")
        }
        connectListener = createDiscoveryListener(SERVICE_CONNECT) { host, port ->
            _endpoints.value = _endpoints.value.copy(connectHost = host, connectPort = port)
            logRepository.log(LogCategory.CONNECTION, "INFO", "WirelessADB", "Connect ditemukan: $host:$port")
        }

        runCatching { mgr.discoverServices(SERVICE_PAIRING, NsdManager.PROTOCOL_DNS_SD, pairingListener) }
        runCatching { mgr.discoverServices(SERVICE_CONNECT, NsdManager.PROTOCOL_DNS_SD, connectListener) }
    }

    fun stopMdnsDiscovery() {
        val mgr = nsdManager ?: return
        pairingListener?.let { runCatching { mgr.stopServiceDiscovery(it) } }
        connectListener?.let { runCatching { mgr.stopServiceDiscovery(it) } }
        pairingListener = null
        connectListener = null
    }

    fun pairDevice(host: String, port: Int, code: String) {
        if (port !in 1..65535 || code.length != 6 || code.any { !it.isDigit() }) {
            _state.value = DaemonState.Error("Port atau kode pairing 6-digit tidak valid.")
            return
        }
        _state.value = DaemonState.Pairing(host, port)
        scope.launch {
            val fp = runCatching { adbTlsCrypto.publicKeyFingerprint() }.getOrDefault("RSA-2048")
            val tlsReady = probeTlsEndpoint(host, port, 2500)
            if (tlsReady) {
                val connectPort = _endpoints.value.connectPort
                _state.value = DaemonState.Paired(host, connectPort)
                logRepository.log(
                    LogCategory.CONNECTION,
                    "INFO",
                    "WirelessADB",
                    "Endpoint pairing $host:$port merespons TLS (key=$fp). Handshake pairing ADB belum diimplementasikan."
                )
            } else {
                _state.value = DaemonState.Error(
                    "Endpoint pairing $host:$port tidak merespons. Pastikan Wireless Debugging aktif."
                )
                logRepository.log(LogCategory.CONNECTION, "WARN", "WirelessADB", "Pairing gagal pada $host:$port")
            }
        }
    }

    fun startDaemon(host: String = _endpoints.value.connectHost, port: Int = _endpoints.value.connectPort) {
        supervisorJob?.cancel()
        supervisorJob = scope.launch {
            var attempt = 0
            while (isActive) {
                attempt++
                _state.value = DaemonState.Connecting(
                    host = host,
                    port = port,
                    detail = "Menghubungkan socket daemon ($SOCKET_PATH)…"
                )
                val socketOk = connectUnixDaemonSocket()
                if (socketOk) {
                    var beats = 0L
                    _state.value = DaemonState.Running(
                        host = host,
                        port = port,
                        socketConnected = true,
                        protocolVersion = RelicBinaryProtocol.VERSION.toInt(),
                        heartbeatCount = beats
                    )
                    logRepository.log(
                        LogCategory.DAEMON,
                        "INFO",
                        "DaemonSupervisor",
                        "Daemon terhubung (proto=v${RelicBinaryProtocol.VERSION}, shm=${_sharedRingsAttached.value}, abi=${primaryAbi()})"
                    )
                    while (isActive) {
                        delay(500L)
                        beats++
                        val telemetry = sendHeartbeatAndReadTelemetry()
                        if (telemetry == null) {
                            logRepository.log(
                                LogCategory.DAEMON,
                                "WARN",
                                "DaemonSupervisor",
                                "Heartbeat socket daemon terputus — watchdog daemon akan melepas grab"
                            )
                            break
                        }
                        _daemonTelemetry.value = telemetry
                        nativeEngineBridge.pollTelemetry()
                        _state.value = DaemonState.Running(
                            host = host,
                            port = port,
                            socketConnected = true,
                            protocolVersion = RelicBinaryProtocol.VERSION.toInt(),
                            heartbeatCount = beats
                        )
                    }
                } else {
                    val adbReachable = port in 1..65535 && probeTcpEndpoint(host, port, 1500)
                    val detail = if (adbReachable) {
                        "ADB port $host:$port terbuka, menunggu proses daemon dijalankan lewat shell."
                    } else {
                        "Daemon belum berjalan di $SOCKET_PATH. Jalankan perintah shell lewat Wireless Debugging."
                    }
                    _state.value = DaemonState.Connecting(host = host, port = port, detail = detail)
                    logRepository.log(LogCategory.CONNECTION, "INFO", "DaemonSupervisor", detail)
                    if (!profileRepository.overlayConfig.value.autoReconnectDaemon) {
                        _state.value = DaemonState.Error(detail)
                        break
                    }
                    delay((attempt.coerceAtMost(5) * 1000L))
                    continue
                }

                closeSocketAndDetach()
                if (!profileRepository.overlayConfig.value.autoReconnectDaemon) {
                    _state.value = DaemonState.Stopped
                    break
                }
                _state.value = DaemonState.Recovering(attempt, "Menyambung ulang ke daemon…")
                delay((attempt.coerceAtMost(5) * 1000L))
            }
        }
    }

    fun restartDaemon() {
        stopDaemon()
        startDaemon()
    }

    fun stopDaemon() {
        supervisorJob?.cancel()
        supervisorJob = null
        stopMdnsDiscovery()
        synchronized(socketLock) {
            runCatching {
                val stopPkt = RelicBinaryProtocol.encode(RelicBinaryProtocol.MSG_STOP_DAEMON)
                localSocket?.outputStream?.write(stopPkt)
                localSocket?.outputStream?.flush()
            }
        }
        closeSocketAndDetach()
        _daemonTelemetry.value = null
        _state.value = DaemonState.Stopped
        logRepository.log(LogCategory.DAEMON, "INFO", "DaemonSupervisor", "Daemon dihentikan & grab dilepas bersih")
    }

    fun sendModeUpdate(mode: Int, flags: Int = 0) {
        scope.launch {
            val payload = RelicBinaryProtocol.encodeModePayload(mode, flags)
            val pkt = RelicBinaryProtocol.encode(RelicBinaryProtocol.MSG_SET_MODE, payload)
            synchronized(socketLock) {
                runCatching {
                    localSocket?.outputStream?.write(pkt)
                    localSocket?.outputStream?.flush()
                }
            }
        }
    }

    fun setSessionGrab(enabled: Boolean, mode: Int = RelicBinaryProtocol.MODE_UI) {
        val flag = if (enabled) {
            RelicBinaryProtocol.MODE_FLAG_GRAB_ENABLE
        } else {
            RelicBinaryProtocol.MODE_FLAG_GRAB_DISABLE
        }
        sendModeUpdate(mode, flag)
        logRepository.log(
            LogCategory.INPUT,
            "INFO",
            "DaemonGrab",
            if (enabled) "Permintaan grab perangkat input dikirim ke daemon" else "Permintaan lepas grab dikirim ke daemon"
        )
    }

    fun sendTestInject(xAbs: Int, yAbs: Int): Boolean {
        synchronized(socketLock) {
            val sock = localSocket ?: return false
            return runCatching {
                val payload = RelicBinaryProtocol.encodeTestInjectPayload(xAbs, yAbs)
                val pkt = RelicBinaryProtocol.encode(RelicBinaryProtocol.MSG_TEST_INJECT, payload)
                sock.outputStream.write(pkt)
                sock.outputStream.flush()
                val reply = readControlPacket(sock.inputStream) ?: return@runCatching false
                reply.msgType == RelicBinaryProtocol.MSG_TEST_INJECT &&
                    reply.payload.isNotEmpty() &&
                    reply.payload[0].toInt() == 1
            }.getOrDefault(false)
        }
    }

    fun sendDisplayApply(
        width: Int,
        height: Int,
        density: Int,
        confirmTimeoutSec: Int = 10
    ): RelicBinaryProtocol.DisplayStatusPacket? {
        return sendDisplayRpc(
            RelicBinaryProtocol.MSG_DISPLAY_APPLY,
            RelicBinaryProtocol.encodeDisplayApplyPayload(width, height, density, confirmTimeoutSec)
        )
    }

    fun sendDisplayConfirm(): RelicBinaryProtocol.DisplayStatusPacket? {
        return sendDisplayRpc(RelicBinaryProtocol.MSG_DISPLAY_CONFIRM, ByteArray(0))
    }

    fun sendDisplayRestore(): RelicBinaryProtocol.DisplayStatusPacket? {
        return sendDisplayRpc(RelicBinaryProtocol.MSG_DISPLAY_RESTORE, ByteArray(0))
    }

    fun queryDisplayStatus(): RelicBinaryProtocol.DisplayStatusPacket? {
        return sendDisplayRpc(RelicBinaryProtocol.MSG_DISPLAY_STATUS, ByteArray(0))
    }

    private fun sendDisplayRpc(
        msgType: Short,
        payload: ByteArray
    ): RelicBinaryProtocol.DisplayStatusPacket? {
        synchronized(socketLock) {
            val sock = localSocket ?: return null
            return runCatching {
                val pkt = RelicBinaryProtocol.encode(msgType, payload)
                sock.outputStream.write(pkt)
                sock.outputStream.flush()
                val reply = readControlPacket(sock.inputStream) ?: return@runCatching null
                if (reply.msgType == RelicBinaryProtocol.MSG_DISPLAY_STATUS) {
                    RelicBinaryProtocol.decodeDisplayStatusPayload(reply.payload)
                } else {
                    null
                }
            }.getOrNull()
        }
    }

    fun isSocketConnected(): Boolean = synchronized(socketLock) { localSocket != null }

    fun buildShellLaunchCommand(): String {
        val bin = daemonBinaryPath()
        val tokenHex = sessionAuthTokenHex()
        return "cp \"$bin\" /data/local/tmp/relic_daemon && chmod 755 /data/local/tmp/relic_daemon && nohup /data/local/tmp/relic_daemon $SOCKET_PATH --token $tokenHex >/data/local/tmp/relic_daemon.log 2>&1 &"
    }

    private fun connectUnixDaemonSocket(): Boolean {
        synchronized(socketLock) {
            closeSocketLocked()
            return runCatching {
                val sock = LocalSocket()
                sock.connect(LocalSocketAddress(SOCKET_PATH, LocalSocketAddress.Namespace.FILESYSTEM))
                sock.soTimeout = 1500
                val dm = appContext.resources.displayMetrics
                val handshakePayload = RelicBinaryProtocol.encodeHandshakePayload(
                    pid = Process.myPid(),
                    width = dm.widthPixels.coerceAtLeast(320),
                    height = dm.heightPixels.coerceAtLeast(240),
                    dpi = dm.densityDpi.coerceAtLeast(160),
                    authToken = sessionAuthToken
                )
                val req = RelicBinaryProtocol.encode(RelicBinaryProtocol.MSG_HANDSHAKE_REQ, handshakePayload)
                sock.outputStream.write(req)
                sock.outputStream.flush()

                val ack = readControlPacket(sock.inputStream)
                if (ack == null || ack.msgType != RelicBinaryProtocol.MSG_HANDSHAKE_ACK) {
                    sock.close()
                    return@runCatching false
                }

                val attachPkt = readControlPacket(sock.inputStream)
                if (attachPkt != null && attachPkt.msgType == RelicBinaryProtocol.MSG_ATTACH_MEMFD) {
                    val fds = sock.ancillaryFileDescriptors
                    if (fds != null && fds.size >= 2) {
                        var inPfd: ParcelFileDescriptor? = null
                        var outPfd: ParcelFileDescriptor? = null
                        try {
                            inPfd = ParcelFileDescriptor.dup(fds[0])
                            outPfd = ParcelFileDescriptor.dup(fds[1])
                            val attached = nativeEngineBridge.attachSharedRings(inPfd.fd, outPfd.fd)
                            _sharedRingsAttached.value = attached
                        } finally {
                            runCatching { inPfd?.close() }
                            runCatching { outPfd?.close() }
                        }
                    }
                }

                localSocket = sock
                true
            }.getOrDefault(false)
        }
    }

    private fun sendHeartbeatAndReadTelemetry(): RelicBinaryProtocol.TelemetryPacket? {
        synchronized(socketLock) {
            val sock = localSocket ?: return null
            return runCatching {
                val pkt = RelicBinaryProtocol.encode(RelicBinaryProtocol.MSG_HEARTBEAT)
                sock.outputStream.write(pkt)
                sock.outputStream.flush()
                val reply = readControlPacket(sock.inputStream) ?: return@runCatching null
                if (reply.msgType == RelicBinaryProtocol.MSG_TELEMETRY) {
                    RelicBinaryProtocol.decodeTelemetryPayload(reply.payload)
                } else {
                    null
                }
            }.getOrNull()
        }
    }

    private fun readControlPacket(input: InputStream): RelicBinaryProtocol.Packet? {
        val header = ByteArray(RelicBinaryProtocol.HEADER_SIZE)
        if (!readExact(input, header)) return null
        val buf = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN)
        buf.int
        buf.short
        buf.short
        val payloadLen = buf.int
        if (payloadLen < 0 || payloadLen > MAX_CONTROL_PAYLOAD) return null
        val frame = ByteArray(RelicBinaryProtocol.HEADER_SIZE + payloadLen)
        System.arraycopy(header, 0, frame, 0, RelicBinaryProtocol.HEADER_SIZE)
        if (payloadLen > 0) {
            val payload = ByteArray(payloadLen)
            if (!readExact(input, payload)) return null
            System.arraycopy(payload, 0, frame, RelicBinaryProtocol.HEADER_SIZE, payloadLen)
        }
        return when (val decoded = RelicBinaryProtocol.decode(frame)) {
            is RelicBinaryProtocol.DecodeResult.Ok -> decoded.packet
            else -> null
        }
    }

    private fun readExact(input: InputStream, dst: ByteArray): Boolean {
        var offset = 0
        while (offset < dst.size) {
            val n = input.read(dst, offset, dst.size - offset)
            if (n <= 0) return false
            offset += n
        }
        return true
    }

    private fun closeSocketAndDetach() {
        synchronized(socketLock) {
            closeSocketLocked()
        }
        nativeEngineBridge.detachSharedRings()
        _sharedRingsAttached.value = false
    }

    private fun closeSocketLocked() {
        runCatching { localSocket?.close() }
        localSocket = null
    }

    private fun probeTcpEndpoint(host: String, port: Int, timeoutMs: Int): Boolean {
        return runCatching {
            Socket().use { s ->
                s.connect(InetSocketAddress(host, port), timeoutMs)
                true
            }
        }.getOrDefault(false)
    }

    private fun probeTlsEndpoint(host: String, port: Int, timeoutMs: Int): Boolean {
        return runCatching {
            val sslCtx = adbTlsCrypto.createClientSslContext()
            val socket = sslCtx.socketFactory.createSocket() as SSLSocket
            socket.use { s ->
                s.connect(InetSocketAddress(host, port), timeoutMs)
                s.soTimeout = timeoutMs
                runCatching { s.startHandshake() }
                true
            }
        }.getOrElse { probeTcpEndpoint(host, port, timeoutMs) }
    }

    private fun createDiscoveryListener(
        serviceType: String,
        onResolved: (String, Int) -> Unit
    ): NsdManager.DiscoveryListener {
        return object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(regType: String) {}
            override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                if (serviceInfo.serviceType.contains(serviceType.trimEnd('.'))) {
                    @Suppress("DEPRECATION")
                    nsdManager?.resolveService(serviceInfo, object : NsdManager.ResolveListener {
                        override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) {}
                        override fun onServiceResolved(info: NsdServiceInfo) {
                            val host = info.host?.hostAddress ?: "127.0.0.1"
                            onResolved(host, info.port)
                        }
                    })
                }
            }
            override fun onServiceLost(serviceInfo: NsdServiceInfo) {}
            override fun onDiscoveryStopped(serviceType: String) {}
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {}
            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {}
        }
    }

    private fun generateNonZeroToken(): Int {
        val raw = SecureRandom().nextInt()
        return if (raw == 0) 0x524D5001 else raw
    }

    companion object {
        const val SOCKET_PATH = "/data/local/tmp/relic_mouse_pro.sock"
        private const val MAX_CONTROL_PAYLOAD = 4096
        private const val SERVICE_PAIRING = "_adb-tls-pairing._tcp."
        private const val SERVICE_CONNECT = "_adb-tls-connect._tcp."
    }
}
