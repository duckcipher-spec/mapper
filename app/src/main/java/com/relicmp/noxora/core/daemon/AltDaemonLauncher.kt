package com.relicmp.noxora.core.daemon

import java.io.File

object AltDaemonLauncher {

    fun isRootAvailable(): Boolean {
        val paths = listOf("/system/bin/su", "/system/xbin/su", "/sbin/su", "/su/bin/su")
        return paths.any { File(it).exists() }
    }

    fun isShizukuInstalled(context: android.content.Context): Boolean = runCatching {
        context.packageManager.getPackageInfo("moe.shizuku.privileged.api", 0)
        true
    }.getOrDefault(false)

    fun launchViaRoot(daemonPath: String, socketName: String, tokenHex: String): Boolean = runCatching {
        val proc = ProcessBuilder("su", "-c", "$daemonPath --socket $socketName --token $tokenHex").start()
        proc.isAlive
    }.getOrDefault(false)
}

