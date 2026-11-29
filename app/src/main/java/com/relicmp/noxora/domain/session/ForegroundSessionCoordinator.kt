package com.relicmp.noxora.domain.session

import com.relicmp.noxora.data.model.GameProfileData
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

sealed interface ForegroundSessionState {
    data object Idle : ForegroundSessionState
    data class Armed(val targetPackage: String) : ForegroundSessionState
    data class Active(
        val packageName: String,
        val grabRequested: Boolean,
        val overlayPending: Boolean
    ) : ForegroundSessionState
}

enum class SessionAction {
    NONE,
    START_GAME_SESSION,
    STOP_GAME_SESSION
}

class ForegroundSessionCoordinator(
    private val ownPackageName: String
) {
    private val _state = MutableStateFlow<ForegroundSessionState>(ForegroundSessionState.Idle)
    val state: StateFlow<ForegroundSessionState> = _state.asStateFlow()

    fun isTransientSystemPackage(packageName: String): Boolean {
        if (packageName.isBlank()) return true
        if (packageName == ownPackageName) return true
        if (packageName == SYSTEM_UI_PKG) return true
        if (packageName.contains("inputmethod") || packageName.contains("keyboard") || packageName.contains("gboard")) {
            return true
        }
        return false
    }

    fun isTargetGamePackage(packageName: String, configuredPackages: Set<String>): Boolean {
        if (packageName == GameProfileData.PKG_FREE_FIRE || packageName == GameProfileData.PKG_FREE_FIRE_MAX) {
            return true
        }
        return packageName in configuredPackages
    }

    fun onGameArmed(targetPackage: String) {
        if (_state.value !is ForegroundSessionState.Active) {
            _state.value = ForegroundSessionState.Armed(targetPackage)
        }
    }

    fun onForegroundPackageChanged(
        packageName: String,
        configuredPackages: Set<String>
    ): SessionAction {
        if (isTransientSystemPackage(packageName)) {
            return SessionAction.NONE
        }
        val isTarget = isTargetGamePackage(packageName, configuredPackages)
        val cur = _state.value
        return if (isTarget) {
            if (cur is ForegroundSessionState.Active && cur.packageName == packageName) {
                SessionAction.NONE
            } else {
                _state.value = ForegroundSessionState.Active(
                    packageName = packageName,
                    grabRequested = true,
                    overlayPending = true
                )
                SessionAction.START_GAME_SESSION
            }
        } else {
            if (cur is ForegroundSessionState.Active) {
                _state.value = ForegroundSessionState.Idle
                SessionAction.STOP_GAME_SESSION
            } else {
                SessionAction.NONE
            }
        }
    }

    fun markOverlayAttached() {
        val cur = _state.value
        if (cur is ForegroundSessionState.Active) {
            _state.value = cur.copy(overlayPending = false)
        }
    }

    fun resetToIdle() {
        _state.value = ForegroundSessionState.Idle
    }

    companion object {
        private const val SYSTEM_UI_PKG = "com.android.systemui"
    }
}
