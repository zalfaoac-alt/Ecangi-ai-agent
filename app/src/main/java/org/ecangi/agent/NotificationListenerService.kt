package org.ecangi.agent

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

/** Ephemeral, bounded notification context. Never store notification contents in logs. */
object GlobalNotifications {
    data class Entry(val packageName: String, val title: String, val text: String, val postedAt: Long)
    private val entries = ArrayDeque<Entry>()
    @Synchronized fun record(entry: Entry) {
        entries.addLast(entry)
        while (entries.size > 30) entries.removeFirst()
    }
    @Synchronized fun getLatestNotifications(): List<Entry> = entries.toList().asReversed()
    @Synchronized fun clear() = entries.clear()
}

class IgnacioNotificationListenerService : NotificationListenerService() {
    override fun onListenerConnected() {
        super.onListenerConnected()
        // Rehydrate active notifications when Android reconnects the listener.
        runCatching { activeNotifications?.forEach { capture(it) } }
    }
    private fun capture(sbn: StatusBarNotification) {
        if (sbn.packageName == packageName) return
        val extras = sbn.notification.extras ?: return
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty().take(160)
        val body = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty().take(600)
        if (title.isBlank() && body.isBlank()) return
        GlobalNotifications.record(GlobalNotifications.Entry(sbn.packageName, title, body, sbn.postTime))
    }
    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn != null) capture(sbn)
    }
    override fun onListenerDisconnected() {
        GlobalNotifications.clear()
        super.onListenerDisconnected()
    }
}
