package org.ecangi.agent.iaaa.promises

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import org.ecangi.agent.R
import org.ecangi.agent.cleanv2.AppLanguage
import org.ecangi.agent.cleanv2.CleanChatActivity
import org.ecangi.agent.iaaa.QuietHours

/** Posts one grouped alert or the daily briefing. On the lock screen it says only that there is something. */
internal class CommitmentAlerts(private val context: Context) {
    private val wording = wording(context)

    fun alert(notices: List<CommitmentNotices.Notice>, conflicts: List<CommitmentConflicts.Conflict>): Boolean {
        val lines = notices.map(wording::notice) + conflicts.map(wording::conflict)
        return post(ALERT_ID, wording.say(R.string.commit_alert_title), lines.joinToString("\n"))
    }

    fun briefing(value: CommitmentBriefing): Boolean =
        post(BRIEFING_ID, wording.say(R.string.commit_brief_title), wording.briefing(value))

    fun trouble(problems: Set<CommitmentHealth.Problem>): Boolean = post(TROUBLE_ID,
        wording.say(R.string.commit_health_title), problems.joinToString("\n", transform = { wording.problem(it) }))

    private fun post(id: Int, title: String, body: String): Boolean {
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, wording.say(R.string.promises_title),
            NotificationManager.IMPORTANCE_DEFAULT))
        val open = PendingIntent.getActivity(context, id,
            Intent(context, CleanChatActivity::class.java).putExtra(CommitmentOpen.EXTRA, true),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val hidden = builder(title).setContentText(wording.say(R.string.commit_alert_hidden)).build()
        val shown = builder(title).setContentText(body.lineSequence().first())
            .setStyle(Notification.BigTextStyle().bigText(body)).setContentIntent(open).setAutoCancel(true)
            .setVisibility(Notification.VISIBILITY_PRIVATE).setPublicVersion(hidden).build()
        val audible = manager.getNotificationChannel(CHANNEL)?.importance != NotificationManager.IMPORTANCE_NONE
        val allowed = manager.areNotificationsEnabled() && audible
        if (allowed) manager.notify(id, shown)
        return allowed
    }

    private fun builder(title: String) = Notification.Builder(context, QuietHours.channelFor(context, CHANNEL))
        .setSmallIcon(android.R.drawable.ic_popup_reminder).setContentTitle(title)

    companion object {
        private const val CHANNEL = "eagle_commitments"
        private const val ALERT_ID = 7011
        private const val BRIEFING_ID = 7012
        private const val TROUBLE_ID = 7013

        fun wording(context: Context): CommitmentWording =
            CommitmentWording { AppLanguage.localized(context).getString(it) }

        /** Stop, or the module switched off: what was shown is withdrawn. */
        fun withdraw(context: Context) {
            val manager = context.getSystemService(NotificationManager::class.java)
            manager.cancel(ALERT_ID)
            manager.cancel(BRIEFING_ID)
            manager.cancel(TROUBLE_ID)
        }
    }
}
