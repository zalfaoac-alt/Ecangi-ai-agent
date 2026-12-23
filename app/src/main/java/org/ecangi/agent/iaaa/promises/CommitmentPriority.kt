package org.ecangi.agent.iaaa.promises

import java.time.LocalDate
import java.time.temporal.ChronoUnit

/** Orders what needs the owner first, and says why. Plain rules on recorded facts; no made-up score. */
internal object CommitmentPriority {
    enum class Level { CRITICAL, HIGH, NORMAL, LOW }
    enum class Reason {
        OVERDUE, DUE_TODAY, DUE_SOON, IMPORTANT, OWNER_LOW, BLOCKS_OTHERS, BLOCKED, POSTPONED, LONG_WAIT, DISPUTED,
        NEEDS_ANSWER, NO_DATE
    }

    data class Ranked(val row: PromiseRecord, val level: Level, val reasons: List<Reason>)

    private const val SOON_DAYS = 3L
    private const val LONG_WAIT_DAYS = 7L
    private const val REPEATED = 2
    private val pressing = setOf(Reason.OVERDUE, Reason.DUE_TODAY)
    private val raising = setOf(Reason.IMPORTANT, Reason.BLOCKS_OTHERS, Reason.POSTPONED)

    fun rank(rows: List<PromiseRecord>, now: Long): List<Ranked> {
        val open = rows.filter { it.status == PromiseStatus.OPEN }
        val byId = rows.associateBy { it.id }
        val needed = open.flatMapTo(hashSetOf()) { CommitmentLifecycle.trackOf(it).needs }
        return open.map { row ->
            val reasons = reasons(row, now, row.id in needed, CommitmentLinks.block(row, byId).blocked)
            Ranked(row, level(reasons), reasons)
        }.sortedWith(compareBy<Ranked> { it.level }.thenBy(nullsLast()) { it.row.due }.thenBy { it.row.id })
    }

    private fun reasons(row: PromiseRecord, now: Long, needed: Boolean, blocked: Boolean): List<Reason> {
        val track = CommitmentLifecycle.trackOf(row)
        val today = CommitmentLifecycle.today(now)
        val waited = ChronoUnit.DAYS.between(CommitmentLifecycle.today(track.origin.sentAt), today)
        val undecided = track.suggestion != null || track.stage == CommitmentStage.PROPOSED
        return listOfNotNull(
            dateReason(row.due, today),
            Reason.IMPORTANT.takeIf { track.importance == CommitmentImportance.HIGH },
            Reason.OWNER_LOW.takeIf { track.importance == CommitmentImportance.LOW },
            Reason.BLOCKS_OTHERS.takeIf { needed },
            Reason.BLOCKED.takeIf { blocked },
            Reason.POSTPONED.takeIf { track.postponed >= REPEATED },
            Reason.LONG_WAIT.takeIf { row.due == null && waited >= LONG_WAIT_DAYS },
            Reason.DISPUTED.takeIf { track.stage == CommitmentStage.DISPUTED },
            Reason.NEEDS_ANSWER.takeIf { undecided })
    }

    private fun dateReason(due: LocalDate?, today: LocalDate): Reason? = when {
        due == null -> Reason.NO_DATE
        due < today -> Reason.OVERDUE
        due == today -> Reason.DUE_TODAY
        due <= today.plusDays(SOON_DAYS) -> Reason.DUE_SOON
        else -> null
    }

    private fun level(reasons: List<Reason>): Level {
        val urgent = reasons.any(pressing::contains)
        val raised = reasons.any(raising::contains)
        return when {
            Reason.OWNER_LOW in reasons -> if (urgent) Level.NORMAL else Level.LOW
            urgent && raised -> Level.CRITICAL
            urgent || Reason.DISPUTED in reasons || raised && Reason.DUE_SOON in reasons -> Level.HIGH
            raised || Reason.DUE_SOON in reasons || Reason.LONG_WAIT in reasons -> Level.NORMAL
            else -> Level.LOW
        }
    }
}
