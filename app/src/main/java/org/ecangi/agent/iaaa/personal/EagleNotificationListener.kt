package org.ecangi.agent.iaaa.personal

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import org.ecangi.agent.iaaa.modules.ModuleRegistry
import org.ecangi.agent.iaaa.screen.ScreenPolicy
import org.json.JSONArray
import org.json.JSONObject
import java.util.ArrayDeque

/**
 * Keeps the last notifications in memory only (never on disk), so the owner can ask "what did I miss?".
 * Banking/payment/password apps and one-time codes are dropped as they arrive.
 */
class EagleNotificationListener : NotificationListenerService() {
    companion object {
        private const val KEEP = 100
        private const val GMAIL = "com.google.android.gm"
        private val recentItems = ArrayDeque<JSONObject>()
        @Volatile var connected = false
            private set

        @Synchronized fun remember(pkg: String, app: String, title: String, text: String, at: Long, key: String = "",
                                   off: () -> Boolean = { false }) {
            if (off()) return   // asked under the lock clear() takes: nothing arrives behind a switch-off
            if (ScreenPolicy.isBlockedPackage(pkg) || ScreenPolicy.isBlockedPackage(app)) return
            if (PersonalData.isSecretNotification("$title $text")) return
            if (title.isBlank() && text.isBlank()) return
            if (key.isNotEmpty()) recentItems.removeIf { it.optString("key") == key }  // an updated notification replaces itself
            recentItems.addFirst(JSONObject().put("key", key).put("app", app).put("title", title.take(200)).put("text", text.take(500))
                .put("time", PersonalData.localTime(at)))
            while (recentItems.size > KEEP) recentItems.removeLast()
        }

        /** The owner switched this module off: Android still delivers notifications, Eagle keeps none of them. */
        fun switchedOff(rows: List<ModuleRegistry.Row>?): Boolean =
            rows.orEmpty().any { it.id == PersonalModule.ID && !it.enabled }

        fun switchedOffNow(): Boolean = switchedOff(ModuleRegistry.activeOrNull()?.rows?.value)

        @Synchronized fun clear() = recentItems.clear()
        @Synchronized fun recent(limit: Int): JSONArray = JSONArray().apply { recentItems.take(limit).forEach { put(JSONObject(it.toString()).apply { remove("key") }) } }
    }

    override fun onListenerConnected() { connected = true }
    override fun onListenerDisconnected() { connected = false; clear() }  // access withdrawn: nothing kept

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        val n = sbn ?: return
        if (n.packageName == packageName) return
        val flags = n.notification?.flags ?: return
        if (flags and (Notification.FLAG_ONGOING_EVENT or Notification.FLAG_GROUP_SUMMARY) != 0) return  // music, downloads, summaries
        if (n.packageName == GMAIL) {
            runCatching { org.ecangi.agent.iaaa.promises.CommitmentWorker.news(applicationContext) }
        }
        val extras = n.notification?.extras ?: return
        val app = runCatching { packageManager.getApplicationLabel(packageManager.getApplicationInfo(n.packageName, 0)).toString() }
            .getOrDefault(n.packageName)
        remember(n.packageName, app, extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty(),
            extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty(), n.postTime, n.key) {
            switchedOffNow() }
    }
}
