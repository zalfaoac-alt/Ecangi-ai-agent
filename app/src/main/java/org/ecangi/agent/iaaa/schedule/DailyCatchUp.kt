package org.ecangi.agent.iaaa.schedule

import android.content.Context
import java.time.Duration
import java.time.LocalDateTime

/** A daily task whose hour passed while the phone was off: done late when that still helps, otherwise said (NTF-14). */
internal object DailyCatchUp {
    enum class Decision { NOTHING, RUN, LOST }

    const val LOST = "missed_phone_off"
    private const val STILL_USEFUL_HOURS = 3L

    /** Pure. Entries that were never planned with their minute recorded are left alone. */
    fun decide(e: ScheduleStore.Entry, now: LocalDateTime): Decision {
        val planned = runCatching { LocalDateTime.parse(e.plannedFor) }.getOrNull()
        val ran = runCatching { LocalDateTime.parse(e.lastRun) }.getOrNull()
        return when {
            !e.daily || !e.runnable || planned == null || planned.isAfter(now) -> Decision.NOTHING
            ran != null && !ran.isBefore(planned) -> Decision.NOTHING
            Duration.between(planned, now).toHours() < STILL_USEFUL_HOURS -> Decision.RUN
            else -> Decision.LOST
        }
    }

    fun settle(context: Context, e: ScheduleStore.Entry, now: LocalDateTime) {
        settle(ScheduledWorker.store(context), e, now) { id, whenDue -> ScheduledWorker.run(context, id, whenDue) }
    }

    internal fun settle(store: ScheduleStore, snapshot: ScheduleStore.Entry, now: LocalDateTime,
                        run: (String, String) -> Unit) {
        fun same(current: ScheduleStore.Entry) =
            current.turn == snapshot.turn && current.plannedFor == snapshot.plannedFor
        when (decide(snapshot, now)) {
            Decision.RUN -> store.get(snapshot.id)?.takeIf { same(it) && decide(it, now) == Decision.RUN }
                ?.let { run(it.id, it.plannedFor) }
            Decision.LOST -> store.update(snapshot.id) { current ->
                if (!same(current) || decide(current, now) != Decision.LOST) current else
                    current.recordMiss(current.plannedFor, "", LOST)
                        .copy(lastRun = current.plannedFor, lastStatus = LOST, lastResult = "")
            }
            Decision.NOTHING -> Unit
        }
    }
}
