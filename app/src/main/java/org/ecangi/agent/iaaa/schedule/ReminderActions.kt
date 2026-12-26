package org.ecangi.agent.iaaa.schedule

import android.app.Notification
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import org.ecangi.agent.cleanv2.tr
import org.ecangi.agent.iaaa.notice.Notices
import java.time.LocalDateTime
import java.time.temporal.ChronoUnit

/**
 * Buttons under a reminder: again in ten minutes, in an hour, or tomorrow.
 * The text stays on the phone and is never re-read.
 */
class ReminderActions : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getStringExtra(ID) ?: return
        val minutes = intent.getIntExtra(MINUTES, 0).takeIf { it in CHOICES } ?: return
        runCatching { snooze(context, id, intent.getStringExtra(OCCASION).orEmpty(), minutes) }
    }

    companion object {
        private const val ID = "reminder_id"
        private const val MINUTES = "reminder_minutes"
        private const val OCCASION = "reminder_occasion"
        private const val SHORT = 10
        private const val LONG = 60
        private const val TOMORROW = 24 * 60
        internal val CHOICES = listOf(SHORT, LONG, TOMORROW)

        /**
         * The [occasion] that rang, once more; a repeating one keeps its own next occasion besides. Each occasion is
         * postponed once: a button pressed again, or left from an older notice, adds nothing.
         */
        internal fun snooze(context: Context, id: String, occasion: String, minutes: Int): Boolean {
            val store = ScheduledWorker.store(context)
            // It stays tied to what it is about: a promise kept in the meantime will not ring.
            val about = store.get(id)?.let { ReminderLinks.about(context, it) }.orEmpty()
            val later = store.again(id, occasion, again(LocalDateTime.now(), minutes), about) ?: return false
            runCatching { ScheduledWorker.plan(context, later) }.onFailure { failure ->
                store.update(later.id) { it.copy(enabled = false) }
                store.update(id) { if (it.offer.isEmpty()) it.copy(offer = occasion) else it }
                throw failure
            }
            // Only when the new time is really registered does the old notice go away, and no newer one with it.
            Notices.withdraw(context, key(id), noticeId(id)) { it.occasion == occasion }
            return true
        }

        /** Pure: a waiting reminder put off from its own hour, not from now (NTF-10). */
        internal fun postponed(e: ScheduleStore.Entry, now: LocalDateTime, minutes: Int): ScheduleStore.Entry {
            val due = ScheduledWorker.nextRun(e, now)?.takeIf { it.isAfter(now) } ?: now
            return ReminderRequest.moved(e, LocalDateTime.parse(again(due, minutes)), "")
        }

        internal fun postpone(context: Context, id: String, minutes: Int) {
            ScheduledWorker.store(context).update(id) {
                if (it.runnable && !it.daily) postponed(it, LocalDateTime.now(), minutes) else it
            }?.let { ScheduledWorker.plan(context, it) }
        }

        /** Switched off or back on, never deleted: he can take it back. */
        internal fun turn(context: Context, id: String, on: Boolean) {
            ScheduledWorker.store(context).update(id) { it.copy(enabled = on, offer = if (on) it.offer else "") }
                ?.let { ScheduledWorker.plan(context, it) }
            if (!on) Notices.withdraw(context, key(id), noticeId(id))
        }

        internal fun key(id: String): String = "reminder:$id"
        internal fun label(minutes: Int): String = when (minutes) {
            SHORT -> tr("بعد 10 دقائق")
            LONG -> tr("بعد ساعة")
            else -> tr("غداً")
        }

        /** The same choices for a reminder that has not rung yet: added to its own hour. */
        internal fun later(minutes: Int): String = when (minutes) {
            SHORT -> tr("+10 دقائق")
            LONG -> tr("+ساعة")
            else -> tr("+يوم")
        }

        internal fun noticeId(id: String): Int = id.hashCode() and Int.MAX_VALUE

        /** Whole minutes, never earlier than asked: 12:00:40 plus ten is 12:11, not 12:10. */
        internal fun again(now: LocalDateTime, minutes: Int): String {
            val at = now.plusMinutes(minutes.toLong())
            val whole = at.truncatedTo(ChronoUnit.MINUTES)
            return (if (whole.isBefore(at)) whole.plusMinutes(1) else whole).toString()
        }

        internal fun attach(context: Context, builder: Notification.Builder, id: String, occasion: String) {
            CHOICES.forEach { minutes ->
                val open = Intent(context, ReminderActions::class.java).setAction("snooze-$id-$occasion-$minutes")
                    .putExtra(ID, id).putExtra(MINUTES, minutes).putExtra(OCCASION, occasion)
                val act = PendingIntent.getBroadcast(context, 0, open,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
                builder.addAction(Notification.Action.Builder(null, label(minutes), act).build())
            }
        }
    }
}
