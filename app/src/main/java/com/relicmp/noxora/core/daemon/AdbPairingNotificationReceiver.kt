package com.relicmp.noxora.core.daemon

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.RemoteInput
import com.relicmp.noxora.RelicApplication
import com.relicmp.noxora.domain.session.SessionEvent

class AdbPairingNotificationReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val container = RelicApplication.from(context).container
        when (intent.action) {
            AdbPairingNotifier.ACTION_SUBMIT_PAIRING_CODE -> {
                val input = RemoteInput.getResultsFromIntent(intent)
                    ?.getCharSequence(AdbPairingNotifier.KEY_PAIRING_REPLY)
                    ?.toString()
                    ?.trim()
                    .orEmpty()
                val host = intent.getStringExtra(AdbPairingNotifier.EXTRA_HOST)
                    ?: container.wirelessAdbManager.endpoints.value.pairingHost
                val fallbackPort = intent.getIntExtra(
                    AdbPairingNotifier.EXTRA_PAIR_PORT,
                    container.wirelessAdbManager.endpoints.value.pairingPort
                )
                container.sessionBus.emit(SessionEvent.AdbPairingCodeSubmitted(input))
                container.hostingRepository.handleNotificationPairingReply(host, fallbackPort, input)
            }
            AdbPairingNotifier.ACTION_CONNECT_NOW -> {
                container.sessionBus.emit(SessionEvent.AdbConnectRequestedFromNotification)
                container.hostingRepository.connectFromNotification()
            }
            AdbPairingNotifier.ACTION_DISMISS_PAIRING -> {
                container.hostingRepository.stopPairingNotification()
            }
        }
    }
}
