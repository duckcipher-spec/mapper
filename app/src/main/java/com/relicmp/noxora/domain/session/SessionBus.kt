package com.relicmp.noxora.domain.session

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow

sealed interface SessionEvent {
    data class GameLaunched(val packageName: String, val timestampMs: Long = System.currentTimeMillis()) : SessionEvent
    data class ForegroundAppChanged(
        val packageName: String,
        val isTargetGame: Boolean,
        val timestampMs: Long = System.currentTimeMillis()
    ) : SessionEvent
    data object SessionExitRequested : SessionEvent
    data class AdbPairingCodeSubmitted(val rawInput: String) : SessionEvent
    data object AdbConnectRequestedFromNotification : SessionEvent
}

class SessionBus {
    private val _events = MutableSharedFlow<SessionEvent>(replay = 1, extraBufferCapacity = 32)
    val events: SharedFlow<SessionEvent> = _events.asSharedFlow()

    fun emit(event: SessionEvent): Boolean {
        return _events.tryEmit(event)
    }
}
