package com.relicmp.noxora

import android.app.Application
import android.content.Context
import com.relicmp.noxora.core.crash.CrashSupervisor
import com.relicmp.noxora.core.daemon.AdbPairingNotifier
import com.relicmp.noxora.core.daemon.AdbTlsCrypto
import com.relicmp.noxora.core.daemon.ConnectionManager
import com.relicmp.noxora.core.daemon.WirelessAdbManager
import com.relicmp.noxora.core.nativeengine.NativeEngineBridge
import com.relicmp.noxora.data.repository.HostingRepository
import com.relicmp.noxora.data.repository.LogRepository
import com.relicmp.noxora.data.repository.ProfileRepository
import com.relicmp.noxora.data.serializer.ProfileSerializer
import com.relicmp.noxora.data.store.AppPreferencesDataStore
import com.relicmp.noxora.domain.display.DisplayGeometryTracker
import com.relicmp.noxora.domain.game.FreeFireDetector
import com.relicmp.noxora.domain.permission.PermissionManager
import com.relicmp.noxora.domain.session.ForegroundSessionCoordinator
import com.relicmp.noxora.domain.session.SessionBus
import com.relicmp.noxora.domain.validator.MappingValidator

class RelicContainer(context: Context) {
    val logRepository = LogRepository(context)
    val preferencesDataStore = AppPreferencesDataStore(context)
    val sessionBus = SessionBus()
    val foregroundSessionCoordinator = ForegroundSessionCoordinator(context.applicationContext.packageName)
    val profileSerializer = ProfileSerializer()
    val profileRepository = ProfileRepository(context, profileSerializer, logRepository, preferencesDataStore)
    val mappingValidator = MappingValidator()
    val permissionManager = PermissionManager(context, profileRepository)
    val freeFireDetector = FreeFireDetector(context)
    val displayGeometryTracker = DisplayGeometryTracker(context)
    val nativeEngineBridge = NativeEngineBridge(logRepository)
    val adbTlsCrypto = AdbTlsCrypto(context)
    val wirelessAdbManager = WirelessAdbManager(
        context,
        profileRepository,
        logRepository,
        nativeEngineBridge,
        adbTlsCrypto
    )
    val connectionManager = ConnectionManager(
        wirelessAdbManager,
        nativeEngineBridge,
        adbTlsCrypto,
        logRepository
    )
    val adbPairingNotifier = AdbPairingNotifier(context)
    val displayOverrideManager = com.relicmp.noxora.core.display.DisplayOverrideManager(
        transport = com.relicmp.noxora.core.display.WirelessDisplayDaemonTransport(wirelessAdbManager),
        preferencesDataStore = preferencesDataStore,
        geometryTracker = displayGeometryTracker,
        logRepository = logRepository,
        wirelessAdbManager = wirelessAdbManager
    )
    val hostingRepository = HostingRepository(
        wirelessAdbManager,
        connectionManager,
        adbPairingNotifier,
        logRepository
    )
    val crashSupervisor = CrashSupervisor(
        logRepository,
        wirelessAdbManager,
        preferencesDataStore,
        displayOverrideManager
    )
}

class RelicApplication : Application() {

    lateinit var container: RelicContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = RelicContainer(this)
        container.crashSupervisor.install()
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= TRIM_MEMORY_RUNNING_LOW) {
            container.logRepository.trimForLowMemory()
        }
    }

    override fun onLowMemory() {
        super.onLowMemory()
        container.logRepository.trimForLowMemory()
    }

    companion object {
        fun from(context: Context): RelicApplication = context.applicationContext as RelicApplication
    }
}
