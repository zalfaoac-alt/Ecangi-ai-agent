package org.ecangi.agent.iaaa.screen

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import org.ecangi.agent.cleanv2.CleanChatActivity

/** Explicit, non-exported owner controls replace the permanent floating buttons. */
class EagleOwnerControlReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        ScreenPolicy.attach(context)
        when (intent.action) {
            STOP -> ScreenPolicy.stopAll(byOwner = true)
            RESUME -> ScreenPolicy.resume(byOwner = true)
            else -> return
        }
        EagleAccessibilityService.instance?.refreshOwnerControls()
    }

    companion object {
        private const val CHANNEL = "eagle_owner_controls"
        private const val ID = 7104
        private const val STOP = "org.ecangi.agent.owner.STOP"
        private const val RESUME = "org.ecangi.agent.owner.RESUME"
        internal fun action(stopped: Boolean): String = if (stopped) RESUME else STOP
        internal fun label(stopped: Boolean): String = if (stopped) "تفعيل Eagle" else "إيقاف Eagle"
        fun publish(context: Context): Boolean = runCatching {
            val manager = context.getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(NotificationChannel(CHANNEL, "Eagle — التحكم", NotificationManager.IMPORTANCE_LOW))
            if (!manager.areNotificationsEnabled() || manager.getNotificationChannel(CHANNEL)?.importance == NotificationManager.IMPORTANCE_NONE)
                return false
            val stopped = ScreenPolicy.stopped.get()
            val toggle = PendingIntent.getBroadcast(context, if (stopped) ID + 1 else ID,
                Intent(context, EagleOwnerControlReceiver::class.java).setAction(action(stopped)),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            val open = PendingIntent.getActivity(context, ID, Intent(context, CleanChatActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            manager.notify(ID, Notification.Builder(context, CHANNEL).setSmallIcon(android.R.drawable.ic_menu_info_details)
                .setContentTitle("Eagle AI").setContentText(if (stopped) "الوكيل متوقف" else "الوكيل مفعّل")
                .setContentIntent(open).addAction(Notification.Action.Builder(null, label(stopped), toggle).build())
                .setVisibility(Notification.VISIBILITY_PRIVATE).setOngoing(true).build())
            true
        }.getOrDefault(false)
        fun cancel(context: Context) { context.getSystemService(NotificationManager::class.java).cancel(ID) }
    }
}
