package com.relicmp.noxora.domain.permission

import android.Manifest
import android.app.AppOpsManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.PowerManager
import android.os.Process
import android.provider.Settings
import androidx.core.content.ContextCompat
import com.relicmp.noxora.core.foreground.ForegroundMonitorAccessibilityService
import com.relicmp.noxora.core.service.RelicForegroundService
import com.relicmp.noxora.data.repository.ProfileRepository

data class PermissionSnapshot(
    val storageGranted: Boolean,
    val overlayGranted: Boolean,
    val batteryGranted: Boolean,
    val notificationGranted: Boolean,
    val persistentServiceRunning: Boolean,
    val foregroundDetectorGranted: Boolean
) {
    val activeCount: Int
        get() = listOf(
            storageGranted,
            overlayGranted,
            batteryGranted,
            notificationGranted && persistentServiceRunning,
            foregroundDetectorGranted
        ).count { it }

    val totalCount: Int = 5
}

class PermissionManager(
    context: Context,
    private val profileRepository: ProfileRepository
) {
    private val appContext = context.applicationContext

    fun snapshot(): PermissionSnapshot {
        val storageOk = hasStorageAccess()
        val overlayOk = Settings.canDrawOverlays(appContext)
        val batteryOk = isIgnoringBatteryOptimizations()
        val notifOk = hasPostNotificationsPermission()
        val serviceOk = RelicForegroundService.isRunning.value
        val fgOk = isAccessibilityEnabled() || hasUsageStatsPermission()
        return PermissionSnapshot(
            storageGranted = storageOk,
            overlayGranted = overlayOk,
            batteryGranted = batteryOk,
            notificationGranted = notifOk,
            persistentServiceRunning = serviceOk,
            foregroundDetectorGranted = fgOk
        )
    }

    fun hasStorageAccess(): Boolean {
        val safGranted = !profileRepository.getStorageTreeUri().isNullOrBlank()
        val allFiles = Environment.isExternalStorageManager()
        return safGranted || allFiles
    }

    fun hasPostNotificationsPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                appContext,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    fun isIgnoringBatteryOptimizations(): Boolean {
        val pm = appContext.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return false
        return pm.isIgnoringBatteryOptimizations(appContext.packageName)
    }

    fun isAccessibilityEnabled(): Boolean {
        val expected = ComponentName(appContext, ForegroundMonitorAccessibilityService::class.java).flattenToString()
        val enabled = Settings.Secure.getString(
            appContext.contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ) ?: return false
        return enabled.split(':').any { it.equals(expected, ignoreCase = true) }
    }

    fun hasUsageStatsPermission(): Boolean {
        val appOps = appContext.getSystemService(Context.APP_OPS_SERVICE) as? AppOpsManager ?: return false
        val mode = appOps.unsafeCheckOpNoThrow(
            AppOpsManager.OPSTR_GET_USAGE_STATS,
            Process.myUid(),
            appContext.packageName
        )
        return mode == AppOpsManager.MODE_ALLOWED
    }

    fun buildOverlaySettingsIntent(): Intent = Intent(
        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
        Uri.parse("package:${appContext.packageName}")
    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    fun buildBatteryExemptionIntent(): Intent = Intent(
        Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
        Uri.parse("package:${appContext.packageName}")
    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    fun buildAllFilesStorageIntent(): Intent = Intent(
        Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
        Uri.parse("package:${appContext.packageName}")
    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    fun buildAccessibilityIntent(): Intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    fun buildWirelessDebuggingIntent(): Intent = Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    fun resolveOemBatteryIntent(): Intent {
        val candidates = listOf(
            ComponentName("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity"),
            ComponentName("com.coloros.safecenter", "com.coloros.safecenter.permission.startup.StartupAppListActivity"),
            ComponentName("com.oplus.safecenter", "com.oplus.safecenter.startupapp.StartupAppListActivity"),
            ComponentName("com.vivo.permissionmanager", "com.vivo.permissionmanager.activity.BgStartUpManagerActivity"),
            ComponentName("com.samsung.android.lool", "com.samsung.android.sm.battery.ui.BatteryActivity"),
            ComponentName("com.asus.mobilemanager", "com.asus.mobilemanager.powersaver.PowerSaverSettings")
        )
        val pm = appContext.packageManager
        for (cn in candidates) {
            val intent = Intent().setComponent(cn).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (pm.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY) != null) {
                return intent
            }
        }
        return Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}
