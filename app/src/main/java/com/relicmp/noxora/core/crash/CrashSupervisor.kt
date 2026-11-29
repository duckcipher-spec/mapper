package com.relicmp.noxora.core.crash

import com.relicmp.noxora.core.daemon.WirelessAdbManager
import com.relicmp.noxora.data.model.LogCategory
import com.relicmp.noxora.data.repository.LogRepository
import com.relicmp.noxora.data.store.AppPreferencesDataStore
import com.relicmp.noxora.data.store.CrashSessionMarker
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull

class CrashSupervisor(
    private val logRepository: LogRepository,
    private val wirelessAdbManager: WirelessAdbManager,
    private val preferencesDataStore: AppPreferencesDataStore,
    private val displayOverrideManager: com.relicmp.noxora.core.display.DisplayOverrideManager? = null
) {
    private var previousHandler: Thread.UncaughtExceptionHandler? = null

    val lastCrashFlow: Flow<CrashSessionMarker> = preferencesDataStore.lastCrashFlow

    fun install() {
        if (previousHandler != null) return
        previousHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            runCatching {
                val summary = "${throwable.javaClass.simpleName}: ${throwable.message.orEmpty()}"
                logRepository.log(
                    LogCategory.CRASH,
                    "FATAL",
                    "Uncaught:${thread.name}",
                    "$summary\n${throwable.stackTraceToString().take(800)}"
                )
                runBlocking {
                    withTimeoutOrNull(400L) {
                        preferencesDataStore.markLastCrash(System.currentTimeMillis(), summary)
                        displayOverrideManager?.restoreOriginal("Crash recovery")
                    }
                }
                wirelessAdbManager.stopDaemon()
            }
            previousHandler?.uncaughtException(thread, throwable)
        }
    }

    suspend fun clearLastCrashMarker() {
        preferencesDataStore.clearLastCrash()
    }
}
