package com.relicmp.noxora.data.repository

import android.content.Context
import com.relicmp.noxora.data.model.LogCategory
import com.relicmp.noxora.data.model.LogEntry
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class LogRepository(context: Context) {
    private val appContext = context.applicationContext
    private val crashFile = File(appContext.filesDir, "native_and_jvm_crash.log")
    private val rotatingStore = RotatingLogFileStore(File(appContext.filesDir, "logs"))
    private val lock = Any()
    private val ring = ArrayDeque<LogEntry>(MAX_ENTRIES)
    private val _entries = MutableStateFlow<List<LogEntry>>(emptyList())
    val entries: StateFlow<List<LogEntry>> = _entries.asStateFlow()

    init {
        ingestPersistedCrashLog()
    }

    fun crashLogPath(): String = crashFile.absolutePath

    fun rotatingLogBytes(): Long = rotatingStore.totalBytes()

    fun log(category: LogCategory, level: String, tag: String, message: String) {
        val entry = LogEntry(
            timestampMs = System.currentTimeMillis(),
            category = category,
            level = level,
            tag = tag,
            message = message
        )
        val formatted = formatEntry(entry)
        synchronized(lock) {
            if (ring.size >= MAX_ENTRIES) {
                ring.removeFirst()
            }
            ring.addLast(entry)
            _entries.value = ring.toList()
        }
        runCatching { rotatingStore.appendLine(formatted) }
        if (category == LogCategory.CRASH) {
            runCatching {
                crashFile.appendText("$formatted\n")
            }
        }
    }

    fun clear(category: LogCategory? = null) {
        synchronized(lock) {
            if (category == null) {
                ring.clear()
                runCatching { crashFile.writeText("") }
                runCatching { rotatingStore.clear() }
            } else {
                val kept = ring.filter { it.category != category }
                ring.clear()
                ring.addAll(kept)
                if (category == LogCategory.CRASH) {
                    runCatching { crashFile.writeText("") }
                }
            }
            _entries.value = ring.toList()
        }
    }

    fun trimForLowMemory() {
        synchronized(lock) {
            while (ring.size > LOW_MEMORY_CAP) {
                ring.removeFirst()
            }
            _entries.value = ring.toList()
        }
    }

    fun formatAll(category: LogCategory? = null, query: String = ""): String {
        val q = query.trim().lowercase(Locale.US)
        val list = _entries.value.let { items ->
            val byCat = if (category == null) items else items.filter { it.category == category }
            if (q.isEmpty()) {
                byCat
            } else {
                byCat.filter { entry ->
                    entry.tag.lowercase(Locale.US).contains(q) ||
                        entry.message.lowercase(Locale.US).contains(q) ||
                        entry.level.lowercase(Locale.US).contains(q) ||
                        entry.category.name.lowercase(Locale.US).contains(q)
                }
            }
        }
        return list.joinToString("\n") { formatEntry(it) }
    }

    fun writeShareableLogFile(category: LogCategory? = null): File {
        val dir = File(appContext.cacheDir, "logs_export").apply { mkdirs() }
        val file = File(dir, "relic_mouse_pro_logs.txt")
        val content = if (category == null) {
            rotatingStore.readAllLines().joinToString("\n").ifBlank { formatAll(null) }
        } else {
            formatAll(category)
        }
        file.writeText(content.ifBlank { "Tidak ada log." })
        return file
    }

    private fun ingestPersistedCrashLog() {
        if (!crashFile.isFile || crashFile.length() == 0L) return
        val lines = runCatching { crashFile.readLines().takeLast(30) }.getOrDefault(emptyList())
        for (line in lines) {
            if (line.isNotBlank()) {
                log(LogCategory.CRASH, "ERROR", "RecoveredCrash", line)
            }
        }
    }

    private fun formatEntry(entry: LogEntry): String {
        val fmt = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)
        return "[${fmt.format(Date(entry.timestampMs))}] [${entry.category.name}/${entry.level}] ${entry.tag}: ${entry.message}"
    }

    companion object {
        private const val MAX_ENTRIES = 600
        private const val LOW_MEMORY_CAP = 120
    }
}
