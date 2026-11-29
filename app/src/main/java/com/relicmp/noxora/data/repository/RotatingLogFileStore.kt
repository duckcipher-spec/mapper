package com.relicmp.noxora.data.repository

import java.io.File

class RotatingLogFileStore(
    private val directory: File,
    private val maxBytesPerFile: Long = 256L * 1024L
) {
    private val lock = Any()
    private val currentFile = File(directory, "relic_logs_current.log")
    private val previousFile = File(directory, "relic_logs_previous.log")

    init {
        directory.mkdirs()
    }

    fun appendLine(line: String) {
        synchronized(lock) {
            val payload = "$line\n".toByteArray(Charsets.UTF_8)
            if (currentFile.exists() && currentFile.length() + payload.size > maxBytesPerFile) {
                if (previousFile.exists()) {
                    previousFile.delete()
                }
                currentFile.renameTo(previousFile)
            }
            currentFile.appendBytes(payload)
        }
    }

    fun readAllLines(): List<String> {
        synchronized(lock) {
            val out = mutableListOf<String>()
            if (previousFile.isFile) {
                out.addAll(previousFile.readLines())
            }
            if (currentFile.isFile) {
                out.addAll(currentFile.readLines())
            }
            return out
        }
    }

    fun clear() {
        synchronized(lock) {
            if (currentFile.exists()) currentFile.delete()
            if (previousFile.exists()) previousFile.delete()
        }
    }

    fun totalBytes(): Long {
        synchronized(lock) {
            val a = if (currentFile.isFile) currentFile.length() else 0L
            val b = if (previousFile.isFile) previousFile.length() else 0L
            return a + b
        }
    }
}
