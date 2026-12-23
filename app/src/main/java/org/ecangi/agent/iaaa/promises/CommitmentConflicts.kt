package org.ecangi.agent.iaaa.promises

import java.time.LocalDate
import java.time.LocalTime

/** One event of the owner's own calendar, read on the phone only and never sent anywhere. */
internal data class CalendarSlot(val title: String, val day: LocalDate, val from: LocalTime?, val to: LocalTime?)

/** Finds commitments that cannot comfortably stand together. It explains and suggests; it changes nothing. */
internal object CommitmentConflicts {
    enum class Kind { SAME_HOUR, CROWDED_DAY, CALENDAR, NEEDED_LATER, DOUBLE_PROMISE, BROKEN_NEED }
    enum class Advice { MOVE_ONE, START_EARLY, RESCHEDULE, ASK_EARLIER, CONFIRM_WHICH, FIND_ANOTHER_WAY }

    data class Conflict(val kind: Kind, val rows: List<PromiseRecord>, val event: String = "") {
        val advice: Advice get() = when (kind) {
            Kind.SAME_HOUR -> Advice.MOVE_ONE
            Kind.CROWDED_DAY -> Advice.START_EARLY
            Kind.CALENDAR -> Advice.RESCHEDULE
            Kind.NEEDED_LATER -> Advice.ASK_EARLIER
            Kind.DOUBLE_PROMISE -> Advice.CONFIRM_WHICH
            Kind.BROKEN_NEED -> Advice.FIND_ANOTHER_WAY
        }

        /** The same conflict keeps the same key, so it is announced once. */
        val key: String get() = kind.name + ":" + rows.map { it.id }.sorted().joinToString(",") + ":" +
            rows.mapNotNull { it.due }.minOrNull()
    }

    private const val CROWDED = 3

    fun find(rows: List<PromiseRecord>, calendar: List<CalendarSlot>, now: Long): List<Conflict> {
        val today = CommitmentLifecycle.today(now)
        val open = rows.filter { it.status == PromiseStatus.OPEN && !it.needsReview }
        val mine = open.filter { row -> row.kind == PromiseKind.OWED_BY_OWNER && row.due?.let { it >= today } == true }
        return sameHour(mine) + crowded(mine) + withCalendar(mine, calendar) + needs(open, rows) + doubled(mine)
    }

    private fun hour(row: PromiseRecord): LocalTime? = CommitmentLifecycle.trackOf(row).timing.time

    private fun sameHour(mine: List<PromiseRecord>): List<Conflict> =
        mine.filter { hour(it) != null }.groupBy { it.due to hour(it) }.values.filter { it.size > 1 }
            .map { Conflict(Kind.SAME_HOUR, it) }

    private fun crowded(mine: List<PromiseRecord>): List<Conflict> =
        mine.groupBy { it.due }.values.filter { it.size >= CROWDED }.map { Conflict(Kind.CROWDED_DAY, it) }

    private fun withCalendar(mine: List<PromiseRecord>, calendar: List<CalendarSlot>): List<Conflict> =
        mine.flatMap { row ->
            val at = hour(row)
            calendar.filter { slot -> at != null && slot.day == row.due && covers(slot, at) }
                .map { Conflict(Kind.CALENDAR, listOf(row), it.title) }
        }

    private fun covers(slot: CalendarSlot, at: LocalTime): Boolean =
        slot.from != null && at >= slot.from && (slot.to == null || at < slot.to)

    /** Something he owes by a date waits for something that arrives later, or that fell through. */
    private fun needs(open: List<PromiseRecord>, all: List<PromiseRecord>): List<Conflict> {
        val byId = all.associateBy { it.id }
        return open.flatMap { row ->
            val block = CommitmentLinks.block(row, byId)
            block.waitingFor.filter { need -> row.due != null && need.due != null && need.due > row.due }
                .map { Conflict(Kind.NEEDED_LATER, listOf(row, it)) } +
                block.broken.map { Conflict(Kind.BROKEN_NEED, listOf(row, it)) }
        }
    }

    /** The same words promised to two different people. Whether that is a problem is his to say. */
    private fun doubled(mine: List<PromiseRecord>): List<Conflict> =
        mine.groupBy { CommitmentReply.plain(it.what).lowercase() }.values
            .filter { same -> same.distinctBy(CommitmentPeople::key).size > 1 }
            .map { Conflict(Kind.DOUBLE_PROMISE, it) }
}
