package com.relicmp.noxora

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.relicmp.noxora.data.model.GameProfileData
import com.relicmp.noxora.data.model.LogCategory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = RelicApplication::class)
class RelicAppRobolectricTest {

    @Test
    fun addsFreeFireWithEmptyBlankCanvasAndLogsCrashTrim() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val container = RelicApplication.from(ctx).container

        assertEquals("Relic Mouse Pro", ctx.getString(R.string.app_name))

        val added = container.profileRepository.addGameIfMissing(
            GameProfileData.PKG_FREE_FIRE,
            "Free Fire"
        )
        assertTrue(added.nodes.isEmpty())
        assertEquals(GameProfileData.PKG_FREE_FIRE, container.profileRepository.activeProfile.value?.packageName)

        repeat(200) { i ->
            container.logRepository.log(LogCategory.INPUT, "INFO", "Test", "event-$i")
        }
        container.logRepository.trimForLowMemory()
        assertTrue(container.logRepository.entries.value.size <= 120)
    }

    @Test
    fun autoDetectsLaunchableAppsAndValidatesAdbNotificationReply() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val container = RelicApplication.from(ctx).container

        val detected = container.freeFireDetector.scanAllLaunchableApps()
        assertTrue(detected.size >= 2)
        assertEquals(GameProfileData.PKG_FREE_FIRE, detected[0].packageName)
        assertEquals(GameProfileData.PKG_FREE_FIRE_MAX, detected[1].packageName)

        container.hostingRepository.handleNotificationPairingReply("127.0.0.1", 0, "123")
        assertTrue(container.hostingRepository.status.value.lastNotificationMessage.contains("6 digit"))

        container.hostingRepository.handleNotificationPairingReply("127.0.0.1", 0, "482910")
        assertTrue(container.hostingRepository.status.value.lastNotificationMessage.contains("Port pairing"))
    }
}
