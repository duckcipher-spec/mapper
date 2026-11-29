package com.relicmp.noxora.core.foreground

import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context

class UsageStatsFallbackMonitor(context: Context) {
    private val usageStatsManager =
        context.applicationContext.getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager

    fun queryRecentForegroundPackage(windowMs: Long = 8000L): String? {
        val mgr = usageStatsManager ?: return null
        val end = System.currentTimeMillis()
        val start = end - windowMs
        val events = runCatching { mgr.queryEvents(start, end) }.getOrNull() ?: return null
        val ev = UsageEvents.Event()
        var latestPkg: String? = null
        while (events.hasNextEvent()) {
            events.getNextEvent(ev)
            if (ev.eventType == UsageEvents.Event.ACTIVITY_RESUMED) {
                latestPkg = ev.packageName
            }
        }
        return latestPkg
    }
}
