package org.ecangi.agent.iaaa.schedule

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import org.ecangi.agent.cleanv2.tr
import java.time.LocalDateTime
import java.time.temporal.ChronoUnit

/** Buttons under a reminder: again in ten minutes or in an hour. The text stays on the phone and is never re-read. */
class ReminderActions : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getStringExtra(ID) ?: return
        val minutes = intent.getIntExtra(MINUTES, 0).takeIf { it in CHOICES } ?: return
        runCatching {
            val store = ScheduledWorker.store(context)
            val old = store.get(id) ?: return@runCatching
            val later = store.add(false, again(LocalDateTime.now(), minutes), old.text)
            ScheduledWorker.plan(context, later)
            // Only when the new time is really registered does the old notice go away.
            context.getSystemService(NotificationManager::class.java)?.cancel(noticeId(id))
        }
    }

    companion object {
        private const val ID = "reminder_id"
        private const val MINUTES = "reminder_minutes"
        private const val SHORT = 10
        private const val LONG = 60
        internal val CHOICES = listOf(SHORT, LONG)

        internal fun noticeId(id: String): Int = id.hashCode() and Int.MAX_VALUE

        /** Whole minutes, never earlier than asked: 12:00:40 plus ten is 12:11, not 12:10. */
        internal fun again(now: LocalDateTime, minutes: Int): String {
            val at = now.plusMinutes(minutes.toLong())
            val whole = at.truncatedTo(ChronoUnit.MINUTES)
            return (if (whole.isBefore(at)) whole.plusMinutes(1) else whole).toString()
        }

        internal fun attach(context: Context, builder: Notification.Builder, id: String) {
            CHOICES.forEach { minutes ->
                val open = Intent(context, ReminderActions::class.java).setAction("snooze-$id-$minutes")
                    .putExtra(ID, id).putExtra(MINUTES, minutes)
                val act = PendingIntent.getBroadcast(context, 0, open,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
                val label = if (minutes == SHORT) tr("بعد 10 دقائق") else tr("بعد ساعة")
                builder.addAction(Notification.Action.Builder(null, label, act).build())
            }
        }
    }
}
