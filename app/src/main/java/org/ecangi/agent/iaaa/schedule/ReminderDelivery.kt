package org.ecangi.agent.iaaa.schedule

import android.content.Context
import org.ecangi.agent.cleanv2.tr
import org.ecangi.agent.iaaa.Formats
import org.ecangi.agent.iaaa.notice.Notice
import org.ecangi.agent.iaaa.notice.NoticeKind
import org.ecangi.agent.iaaa.notice.NoticeOutcome
import org.ecangi.agent.iaaa.notice.NoticePlace
import org.ecangi.agent.iaaa.notice.Notices
import java.time.Duration
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit

/** The moment a reminder rings: still wanted, said once, said honestly when late, and its outcome kept. */
internal object ReminderDelivery {
    const val POSTED = "NOTIFICATION_POST_REQUESTED"
    const val SUBJECT_DONE = "subject_done"
    private const val FAILED = "NOTIFICATION_POST_FAILED:"
    private const val LATE_MINUTES = 5L

    fun remind(context: Context, e: ScheduleStore.Entry, path: String, receivedAt: String) {
        val store = ScheduledWorker.store(context)
        if (ReminderLinks.finished(context, e)) ReminderLinks.end(context, store, e)
            else ring(context, store, e, path to receivedAt)
    }

    /** [arrival] is how the alarm reached Eagle, and when. */
    private fun ring(context: Context, store: ScheduleStore, e: ScheduleStore.Entry, arrival: Pair<String, String>) {
        val (path, receivedAt) = arrival
        // Preserve the received stage before asking Android to post, so an interrupted attempt is distinguishable.
        val accepted = store.update(e.id) { current ->
            if (!rings(current, e.occasion)) current else current.copy(
                alarmReceivedAt = received(current, receivedAt),
                deliveryPath = path, lastStatus = "notification_pending")
        }
        if (accepted == null) return
        if (!rings(accepted, e.occasion)) {
            // Meant for an occasion that is over or was moved: nothing is said, and the next one keeps its alarm.
            ScheduledWorker.trace(e.id, "alarm_ignored", "stale_occasion")
            if (accepted.runnable) ScheduledWorker.plan(context, accepted)
            return
        }
        // Recheck under the lock after recording the stage: cancellation still wins.
        val after = store.update(e.id) { current ->
            if (!rings(current, e.occasion)) current else settled(current, post(context, current), LocalDateTime.now())
        }
        if (after != null && after.runnable) ScheduledWorker.plan(context, after)
    }

    /** A repeating reminder keeps the arrival of its latest occasion, a single one its first. */
    private fun received(e: ScheduleStore.Entry, at: String) =
        if (e.repeat.isEmpty()) e.alarmReceivedAt.ifBlank { at } else at

    private fun rings(e: ScheduleStore.Entry, occasion: String) =
        !e.daily && Occasions.rings(e, occasion, ZonedDateTime.now())

    internal fun noticeTime(e: ScheduleStore.Entry, zone: ZoneId): Long =
        e.pinnedInstant?.toEpochMilli() ?: due(e, zone)?.atZone(zone)?.toInstant()?.toEpochMilli() ?: 0

    private fun post(context: Context, e: ScheduleStore.Entry): String {
        val outcome = try {
            val now = ZonedDateTime.now()
            val said = Notices.post(context, Notice(NoticeKind.REMINDER, ReminderActions.key(e.id),
                title(e, now), e.text, NoticePlace.REMINDER, e.id, ReminderActions.noticeId(e.id),
                e.occasion, noticeTime(e, now.zone)))
            when {
                said.delivered -> POSTED
                said.outcome == NoticeOutcome.BLOCKED -> said.reason
                else -> "NOTIFICATION_POST_NOT_ACCEPTED"
            }
        } catch (ex: Exception) {
            FAILED + ex.javaClass.simpleName
        }
        ScheduledWorker.trace(e.id, "notification", outcome)
        return outcome
    }

    private fun due(e: ScheduleStore.Entry, zone: ZoneId = ZoneId.systemDefault()): LocalDateTime? =
        e.pinnedInstant?.atZone(zone)?.toLocalDateTime()
        ?: runCatching { LocalDateTime.parse(e.time) }.getOrNull()

    /** Actual elapsed time, not the wall-clock difference across a daylight-saving transition. */
    internal fun title(e: ScheduleStore.Entry, now: ZonedDateTime): String {
        val local = due(e, now.zone) ?: return tr("تذكير")
        val instant = e.pinnedInstant ?: local.atZone(now.zone).toInstant()
        return if (Duration.between(instant, now.toInstant()).toMinutes() < LATE_MINUTES) tr("تذكير")
        else tr("تذكير متأخر، كان موعده %s", local.format(Formats.formatter("MMM d, uuuu, h:mm a")))
    }

    /** Pure: a reminder that comes late says so, with the time it was meant for (NTF-12, NTF-15). */
    fun title(due: LocalDateTime?, now: LocalDateTime): String =
        if (due == null || Duration.between(due, now).toMinutes() < LATE_MINUTES) tr("تذكير")
        else tr("تذكير متأخر، كان موعده %s", due.format(Formats.formatter("MMM d, uuuu, h:mm a")))

    /**
     * Pure: the entry after it rang. A repeating one goes to its next occasion after now, so days with the phone off
     * bring one reminder and not a heap of them; a rule that has ended switches it off.
     */
    fun settled(e: ScheduleStore.Entry, outcome: String, now: LocalDateTime): ScheduleStore.Entry {
        val posted = outcome == POSTED
        val next = if (e.repeat.isEmpty()) null
            else runCatching { Recurrence.next(e.repeat, LocalDateTime.parse(e.anchor), now) }.getOrNull()
        val stamp = now.truncatedTo(ChronoUnit.MINUTES).toString()
        val status = when {
            outcome.startsWith(FAILED) -> "notification_failed"
            posted -> "notification_post_requested"
            else -> "not_shown"
        }
        val retained = if (posted) e.preserveMiss() else e.recordMiss(stamp, outcome, status)
        return retained.copy(enabled = next != null, offer = if (posted) e.occasion else e.offer,
            time = next?.toString() ?: e.time, lastRun = stamp, lastResult = outcome, lastStatus = status)
    }
}
