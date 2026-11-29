package com.relicmp.noxora

import com.relicmp.noxora.data.repository.RotatingLogFileStore
import com.relicmp.noxora.domain.session.SessionBus
import com.relicmp.noxora.domain.session.SessionEvent
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class RotatingLogAndSessionTest {

    @Test
    fun rotatingLogStoreEnforcesByteCapAndRotatesCleanly() {
        val tempDir: File = Files.createTempDirectory("relic_log_test").toFile()
        try {
            val store = RotatingLogFileStore(tempDir, maxBytesPerFile = 256L)
            repeat(30) { idx ->
                store.appendLine("line-$idx-0123456789abcdefghijklmnopqrstuvwxyz")
            }
            assertTrue(store.totalBytes() <= 600L)
            assertTrue(store.readAllLines().joinToString("\n").contains("line-29"))
            store.clear()
            assertEquals(0L, store.totalBytes())
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun sessionBusEmitsGameLaunchedAndPairingEvents() = runBlocking {
        val bus = SessionBus()
        val launched = SessionEvent.GameLaunched("com.dts.freefireth", timestampMs = 1700000000000L)
        assertTrue(bus.emit(launched))
        assertEquals(launched, bus.events.first())

        val pairing = SessionEvent.AdbPairingCodeSubmitted("37123:482910")
        assertTrue(bus.emit(pairing))
        assertEquals(pairing, bus.events.first())

        assertTrue(bus.emit(SessionEvent.AdbConnectRequestedFromNotification))
        assertEquals(SessionEvent.AdbConnectRequestedFromNotification, bus.events.first())
    }
}
