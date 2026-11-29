package com.relicmp.noxora

import androidx.test.core.app.ApplicationProvider
import com.relicmp.noxora.core.daemon.AdbTlsCrypto
import com.relicmp.noxora.core.daemon.ConnectionPhase
import com.relicmp.noxora.core.daemon.TestInjectResult
import com.relicmp.noxora.data.model.LogCategory
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class ConnectionAndDiagnosticsTest {

    @Test
    fun connectionManagerStartsDisconnectedAndRejectsTestInjectHonestly() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<RelicApplication>()
        val cm = app.container.connectionManager
        assertEquals(ConnectionPhase.DISCONNECTED, cm.phase.value)
        assertFalse(app.container.wirelessAdbManager.isSocketConnected())

        val result = cm.runTestInjection(2400, 1080)
        assertTrue(result is TestInjectResult.Rejected)
        val diag = cm.diagnostics.value
        assertTrue(diag.lastTestInjectSummary.contains("Ditolak"))
        val logs = app.container.logRepository.formatAll(LogCategory.INPUT)
        assertTrue(logs.contains("TestInject"))
    }

    @Test
    fun deployCommandIncludesBinaryPathAndAuthToken() {
        val app = ApplicationProvider.getApplicationContext<RelicApplication>()
        val cmd = app.container.connectionManager.buildAbiDeployCommand()
        val tokenHex = app.container.wirelessAdbManager.sessionAuthTokenHex()
        assertTrue(cmd.contains("/data/local/tmp/relic_daemon"))
        assertTrue(cmd.contains("--token $tokenHex"))
        assertEquals(8, tokenHex.length)
    }

    @Test
    fun adbTlsCryptoPersistsRsaKeyPairAndFingerprint() {
        val app = ApplicationProvider.getApplicationContext<RelicApplication>()
        val crypto1 = AdbTlsCrypto(app)
        val fp1 = crypto1.publicKeyFingerprint()
        assertTrue(crypto1.hasPersistedKeys())
        val crypto2 = AdbTlsCrypto(app)
        val fp2 = crypto2.publicKeyFingerprint()
        assertEquals(fp1, fp2)
        assertTrue(fp1.contains(":"))
    }
}
