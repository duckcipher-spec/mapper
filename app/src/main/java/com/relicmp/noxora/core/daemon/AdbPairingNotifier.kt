package com.relicmp.noxora.core.daemon

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.RemoteInput
import com.relicmp.noxora.R
import com.relicmp.noxora.ui.main.MainActivity

class AdbPairingNotifier(context: Context) {
    private val appContext = context.applicationContext
    private val notificationManager =
        appContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

    init {
        ensureChannel()
    }

    fun showPairingPrompt(host: String, pairingPort: Int, statusOverride: String? = null) {
        ensureChannel()
        val body = statusOverride ?: if (pairingPort in 1..65535) {
            appContext.getString(R.string.adb_notif_port_found, host, pairingPort)
        } else {
            appContext.getString(R.string.adb_notif_waiting)
        }

        val remoteInput = RemoteInput.Builder(KEY_PAIRING_REPLY)
            .setLabel(appContext.getString(R.string.adb_notif_reply_hint))
            .build()

        val replyIntent = Intent(appContext, AdbPairingNotificationReceiver::class.java).apply {
            action = ACTION_SUBMIT_PAIRING_CODE
            putExtra(EXTRA_HOST, host)
            putExtra(EXTRA_PAIR_PORT, pairingPort)
        }
        val replyPending = PendingIntent.getBroadcast(
            appContext,
            REQ_REPLY,
            replyIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
        )

        val replyAction = NotificationCompat.Action.Builder(
            R.drawable.ic_nav_shield,
            appContext.getString(R.string.adb_notif_reply_label),
            replyPending
        ).addRemoteInput(remoteInput).build()

        val connectIntent = Intent(appContext, AdbPairingNotificationReceiver::class.java).apply {
            action = ACTION_CONNECT_NOW
        }
        val connectPending = PendingIntent.getBroadcast(
            appContext,
            REQ_CONNECT,
            connectIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val closeIntent = Intent(appContext, AdbPairingNotificationReceiver::class.java).apply {
            action = ACTION_DISMISS_PAIRING
        }
        val closePending = PendingIntent.getBroadcast(
            appContext,
            REQ_DISMISS,
            closeIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val openAppPending = PendingIntent.getActivity(
            appContext,
            REQ_OPEN,
            Intent(appContext, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(appContext, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_nav_shield)
            .setContentTitle(appContext.getString(R.string.adb_notif_title))
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openAppPending)
            .addAction(replyAction)
            .addAction(R.drawable.ic_gamepad, appContext.getString(R.string.adb_notif_action_connect), connectPending)
            .addAction(R.drawable.ic_exit, appContext.getString(R.string.adb_notif_action_close), closePending)
            .build()

        runCatching { notificationManager.notify(NOTIF_ID, notification) }
    }

    fun showPairingSuccess(host: String, connectPort: Int) {
        val msg = appContext.getString(R.string.adb_notif_paired_ok, host, connectPort)
        showPairingPrompt(host, connectPort, msg)
    }

    fun showPairingFailure(host: String, pairingPort: Int, reason: String) {
        val msg = appContext.getString(R.string.adb_notif_paired_fail, reason)
        showPairingPrompt(host, pairingPort, msg)
    }

    fun dismiss() {
        notificationManager.cancel(NOTIF_ID)
    }

    private fun ensureChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            appContext.getString(R.string.adb_notif_channel_name),
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            setShowBadge(false)
        }
        notificationManager.createNotificationChannel(channel)
    }

    companion object {
        const val CHANNEL_ID = "relic_adb_pairing_channel"
        const val NOTIF_ID = 4102
        const val KEY_PAIRING_REPLY = "key_adb_pairing_reply"
        const val ACTION_SUBMIT_PAIRING_CODE = "com.relicmp.noxora.adb.SUBMIT_PAIRING_CODE"
        const val ACTION_CONNECT_NOW = "com.relicmp.noxora.adb.CONNECT_NOW"
        const val ACTION_DISMISS_PAIRING = "com.relicmp.noxora.adb.DISMISS_PAIRING"
        const val EXTRA_HOST = "extra_host"
        const val EXTRA_PAIR_PORT = "extra_pair_port"
        private const val REQ_REPLY = 201
        private const val REQ_CONNECT = 202
        private const val REQ_DISMISS = 203
        private const val REQ_OPEN = 204
    }
}
