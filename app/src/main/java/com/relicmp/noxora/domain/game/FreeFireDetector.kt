package com.relicmp.noxora.domain.game

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import android.os.Build
import com.relicmp.noxora.data.model.GameProfileData

data class DetectedGame(
    val packageName: String,
    val displayName: String,
    val installed: Boolean
)

data class DetectedAppInfo(
    val packageName: String,
    val displayName: String,
    val installed: Boolean,
    val isFreeFireTarget: Boolean,
    val icon: Drawable?
)

class FreeFireDetector(context: Context) {
    private val appContext = context.applicationContext

    fun scanTargets(): List<DetectedGame> {
        return listOf(
            DetectedGame(
                packageName = GameProfileData.PKG_FREE_FIRE,
                displayName = "Free Fire",
                installed = isInstalled(GameProfileData.PKG_FREE_FIRE)
            ),
            DetectedGame(
                packageName = GameProfileData.PKG_FREE_FIRE_MAX,
                displayName = "Free Fire MAX",
                installed = isInstalled(GameProfileData.PKG_FREE_FIRE_MAX)
            )
        )
    }

    fun scanAllLaunchableApps(): List<DetectedAppInfo> {
        val pm = appContext.packageManager
        val pinnedPackages = listOf(
            GameProfileData.PKG_FREE_FIRE to "Free Fire",
            GameProfileData.PKG_FREE_FIRE_MAX to "Free Fire MAX"
        )
        val pinnedList = pinnedPackages.map { (pkg, fallbackName) ->
            val installed = isInstalled(pkg)
            val icon = if (installed) loadAppIcon(pkg) else null
            val label = if (installed) loadAppLabel(pkg) ?: fallbackName else fallbackName
            DetectedAppInfo(
                packageName = pkg,
                displayName = label,
                installed = installed,
                isFreeFireTarget = true,
                icon = icon
            )
        }
        val pinnedSet = pinnedPackages.map { it.first }.toSet()
        val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val resolved = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.queryIntentActivities(launcherIntent, PackageManager.ResolveInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                pm.queryIntentActivities(launcherIntent, 0)
            }
        }.getOrDefault(emptyList())

        val detectedMap = LinkedHashMap<String, DetectedAppInfo>()
        for (info in resolved) {
            val pkg = info.activityInfo?.packageName ?: continue
            if (pkg == appContext.packageName || pkg in pinnedSet || detectedMap.containsKey(pkg)) {
                continue
            }
            val label = runCatching { info.loadLabel(pm).toString() }.getOrNull()
                ?.takeIf { it.isNotBlank() } ?: pkg
            val icon = runCatching { info.loadIcon(pm) }.getOrNull()
            detectedMap[pkg] = DetectedAppInfo(
                packageName = pkg,
                displayName = label,
                installed = true,
                isFreeFireTarget = false,
                icon = icon
            )
        }
        val othersSorted = detectedMap.values.sortedBy { it.displayName.lowercase() }
        return pinnedList + othersSorted
    }

    fun isInstalled(packageName: String): Boolean {
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                appContext.packageManager.getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                appContext.packageManager.getPackageInfo(packageName, 0)
            }
            true
        }.getOrDefault(false)
    }

    fun loadAppIcon(packageName: String): Drawable? {
        return runCatching { appContext.packageManager.getApplicationIcon(packageName) }.getOrNull()
    }

    private fun loadAppLabel(packageName: String): String? {
        return runCatching {
            val appInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                appContext.packageManager.getApplicationInfo(packageName, PackageManager.ApplicationInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                appContext.packageManager.getApplicationInfo(packageName, 0)
            }
            appContext.packageManager.getApplicationLabel(appInfo).toString()
        }.getOrNull()
    }

    fun buildLaunchIntent(packageName: String): Intent? {
        return appContext.packageManager.getLaunchIntentForPackage(packageName)
            ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
    }
}
