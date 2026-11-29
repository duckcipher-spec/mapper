package com.relicmp.noxora.core.foreground

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent
import com.relicmp.noxora.RelicApplication
import com.relicmp.noxora.data.model.GameProfileData
import com.relicmp.noxora.domain.session.SessionEvent
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class ForegroundMonitorAccessibilityService : AccessibilityService() {

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null || event.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            return
        }
        val pkg = event.packageName?.toString() ?: return
        val container = runCatching { RelicApplication.from(this).container }.getOrNull()
        val coordinator = container?.foregroundSessionCoordinator
        if (coordinator != null && coordinator.isTransientSystemPackage(pkg)) {
            return
        }
        if (pkg == packageName || pkg == "com.android.systemui") {
            return
        }
        val configured = container?.profileRepository?.profiles?.value?.map { it.packageName }?.toSet() ?: emptySet()
        val isTarget = coordinator?.isTargetGamePackage(pkg, configured) ?: isTargetGame(pkg)
        _currentPackage.value = pkg
        _isTargetGameForeground.value = isTarget
        container?.sessionBus?.emit(SessionEvent.ForegroundAppChanged(pkg, isTarget))
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        _isTargetGameForeground.value = false
        runCatching {
            RelicApplication.from(this).container.sessionBus.emit(
                SessionEvent.ForegroundAppChanged("", isTargetGame = false)
            )
        }
        super.onDestroy()
    }

    companion object {
        private val _currentPackage = MutableStateFlow<String?>(null)
        val currentPackage: StateFlow<String?> = _currentPackage.asStateFlow()

        private val _isTargetGameForeground = MutableStateFlow(false)
        val isTargetGameForeground: StateFlow<Boolean> = _isTargetGameForeground.asStateFlow()

        fun isTargetGame(pkg: String?): Boolean {
            return pkg == GameProfileData.PKG_FREE_FIRE || pkg == GameProfileData.PKG_FREE_FIRE_MAX
        }
    }
}
