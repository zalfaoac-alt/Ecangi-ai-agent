package org.ecangi.agent.iaaa.schedule

import java.time.LocalDateTime
import java.time.ZonedDateTime

/** Each alarm and each recovery is meant for one occasion of an entry, and for no other (NTF-03, NTF-05). */
internal object Occasions {
    /** Pure: waiting for its hour, or already rung and not dealt with, also when a restart took its notice away. */
    fun live(e: ScheduleStore.Entry): Boolean = !e.daily && (e.enabled || e.offer.isNotEmpty())

    /** Pure: the occasion the alarm set now is meant for. */
    fun next(e: ScheduleStore.Entry, now: LocalDateTime): String =
        if (e.daily) ScheduledWorker.nextRun(e, now)?.toString().orEmpty() else e.occasion

    /**
     * Pure: may [e] ring or run now for the alarm of [occasion]? Late is fine. Early, moved, or already done is not.
     * An alarm set before occasions were written down has none, and is judged by the hour alone.
     */
    fun rings(e: ScheduleStore.Entry, occasion: String, now: ZonedDateTime): Boolean = when {
        !e.runnable -> false
        e.daily -> dailyDue(e, occasion) && !ran(e, occasion, now.toLocalDateTime())
        else -> (occasion.isEmpty() || occasion == e.occasion) &&
            ScheduledWorker.alarmInstant(e, now.toLocalDateTime(), now.zone)?.isAfter(now.toInstant()) == false
    }

    /** A daily alarm belongs to the configured weekday/time or its explicitly recorded retry only. */
    private fun dailyDue(e: ScheduleStore.Entry, occasion: String): Boolean {
        val due = runCatching { LocalDateTime.parse(occasion) }.getOrNull() ?: return false
        val retry = runCatching { LocalDateTime.parse(e.retryAt) }.getOrNull() == due
        val planned = runCatching { LocalDateTime.parse(e.plannedFor) }.getOrNull()
        return if (e.plannedFor.isNotBlank() && planned != due && !retry) false else {
            val days = ScheduleStore.daySet(e.days)
            retry || due.toLocalTime() == ScheduleStore.timeOfDay(e.time) &&
                (days.isEmpty() || due.dayOfWeek.value in days)
        }
    }

    /** A last run later than now was written under a wrong clock and proves nothing. */
    private fun ran(e: ScheduleStore.Entry, occasion: String, now: LocalDateTime): Boolean {
        val meant = runCatching { LocalDateTime.parse(occasion) }.getOrNull() ?: return false
        val last = runCatching { LocalDateTime.parse(e.lastRun) }.getOrNull()
        return meant.isAfter(now) || last != null && !last.isBefore(meant) && !last.isAfter(now)
    }
}
