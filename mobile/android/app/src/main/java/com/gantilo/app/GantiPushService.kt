package com.gantilo.app

import android.app.Notification
import android.app.PendingIntent
import android.content.Intent
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage

/**
 * Receives data-only FCM messages from the Gantilo server, updates the
 * home-screen widget, and posts a system notification. Tapping the
 * notification opens the WebView shell at the payload's in-app URL.
 */
class GantiPushService : FirebaseMessagingService() {

    override fun onNewToken(token: String) {
        super.onNewToken(token)
        DeviceSync.saveToken(this, token)
    }

    override fun onMessageReceived(message: RemoteMessage) {
        super.onMessageReceived(message)
        val data = message.data
        val title = data["title"]?.takeIf { it.isNotBlank() } ?: "Gantilo"
        val body = data["body"] ?: ""
        val url = data["url"] ?: "/"
        val unread = data["unreadCount"]?.toIntOrNull() ?: 0

        DeviceSync.fetchWidgetConfigAsync(this, force = true)
        DeviceSync.saveWidgetSummary(this, title, body, unread)
        showNotification(title, body, url, unread)
    }

    private fun showNotification(title: String, body: String, url: String, unread: Int) {
        DeviceSync.ensureNotificationChannel(this)

        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(DeviceSync.EXTRA_URL, url)
        }
        val pendingIntent = PendingIntent.getActivity(
            this,
            url.hashCode(),
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        // minSdk is 26, so the channel-id constructor is always available.
        val builder = Notification.Builder(this, DeviceSync.CHANNEL_ID)
        builder.apply {
            setSmallIcon(R.drawable.ic_stat_gantilo)
            setContentTitle(title)
            setContentText(body)
            setStyle(Notification.BigTextStyle().bigText(body))
            if (unread > 0) {
                setSubText("$unread okunmamış bildirim")
                setNumber(unread)
            }
            setContentIntent(pendingIntent)
            setAutoCancel(true)
        }

        val manager = getSystemService(NOTIFICATION_SERVICE) as android.app.NotificationManager
        manager.notify(url.hashCode(), builder.build())
    }
}
