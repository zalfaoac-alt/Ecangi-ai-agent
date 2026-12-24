package org.ecangi.agent.iaaa.promises

import org.ecangi.agent.iaaa.promises.CommitmentFixtures.NOW
import org.ecangi.agent.iaaa.promises.CommitmentFixtures.TODAY
import org.ecangi.agent.iaaa.promises.CommitmentFixtures.row
import org.ecangi.agent.iaaa.promises.CommitmentFixtures.with
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

class CommitmentRoundsTest {
    private fun rent(due: LocalDate) =
        row("a1", due = due).with { it.copy(timing = it.timing.copy(repeat = CommitmentRepeat.MONTHLY)) }

    private fun paid(row: PromiseRecord, on: LocalDate) = CommitmentOwner.decide(row, CommitmentOwner.Decision(
        CommitmentOwner.Action.DONE, on.atTime(12, 0).atZone(PromiseDueDate.beirut).toInstant().toEpochMilli()))

    @Test fun theRentOfTheLastDayStaysOnTheLastDayRoundAfterRound() {
        var row = rent(LocalDate.of(2027, 1, 31))
        val dates = (1..4).map { row = paid(row, checkNotNull(row.due)); row.due.toString() }
        assertEquals(listOf("2027-02-28", "2027-03-31", "2027-04-30", "2027-05-31"), dates)
    }

    @Test fun whatWasFoundIsKeptThroughEveryLaterDate() {
        val first = row("a1", due = TODAY)
        val moved = listOf(3L, 9L).fold(first) { row, days ->
            CommitmentOwner.decide(row, CommitmentOwner.Decision(CommitmentOwner.Action.NEW_DATE, NOW,
                TODAY.plusDays(days)))
        }
        assertEquals(CommitmentFound(PromiseKind.OWED_BY_OWNER, TODAY), CommitmentRounds.found(moved))
        assertEquals(PromiseIdentity.dedupeKey(first), PromiseIdentity.dedupeKey(moved))
        assertNull(CommitmentRounds.next(row("b2", due = TODAY), TODAY))
    }
}
