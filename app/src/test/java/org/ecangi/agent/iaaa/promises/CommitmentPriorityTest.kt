package org.ecangi.agent.iaaa.promises

import org.ecangi.agent.iaaa.promises.CommitmentFixtures.DAY
import org.ecangi.agent.iaaa.promises.CommitmentFixtures.NOW
import org.ecangi.agent.iaaa.promises.CommitmentFixtures.TODAY
import org.ecangi.agent.iaaa.promises.CommitmentFixtures.proof
import org.ecangi.agent.iaaa.promises.CommitmentFixtures.row
import org.ecangi.agent.iaaa.promises.CommitmentFixtures.with
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CommitmentPriorityTest {
    private fun one(row: PromiseRecord) = CommitmentPriority.rank(listOf(row), NOW).single()

    @Test fun theOrderIsExplainedByFacts() {
        val rows = listOf(row("later", due = TODAY.plusDays(20)), row("today", due = TODAY),
            row("late", due = TODAY.minusDays(1)).with { it.copy(importance = CommitmentImportance.HIGH) },
            row("closed", due = TODAY).copy(status = PromiseStatus.DONE))
        val ranked = CommitmentPriority.rank(rows, NOW)
        assertEquals(listOf("late", "today", "later"), ranked.map { it.row.id })
        assertEquals(listOf(CommitmentPriority.Level.CRITICAL, CommitmentPriority.Level.HIGH,
            CommitmentPriority.Level.LOW), ranked.map { it.level })
        assertEquals(listOf(CommitmentPriority.Reason.OVERDUE, CommitmentPriority.Reason.IMPORTANT),
            ranked.first().reasons)
    }

    @Test fun eachReasonHasItsOwnFact() {
        assertTrue(CommitmentPriority.Reason.DUE_SOON in one(row("a1", due = TODAY.plusDays(3))).reasons)
        assertTrue(CommitmentPriority.Reason.NO_DATE in one(row("a1")).reasons)
        val silent = row("a1").with { it.copy(origin = it.origin.copy(sentAt = NOW - 8 * DAY)) }
        assertTrue(CommitmentPriority.Reason.LONG_WAIT in one(silent).reasons)
        assertTrue(CommitmentPriority.Reason.POSTPONED in one(row("a1").with { it.copy(postponed = 2) }).reasons)
        val asked = row("a1").with {
            it.copy(suggestion = CommitmentSuggestion(CommitmentStage.PARTIAL, proof(), null))
        }
        assertTrue(CommitmentPriority.Reason.NEEDS_ANSWER in one(asked).reasons)
        val disputed = one(row("a1").with { it.copy(stage = CommitmentStage.DISPUTED) })
        assertEquals(CommitmentPriority.Level.HIGH, disputed.level)
        val low = one(row("a1", due = TODAY).with { it.copy(importance = CommitmentImportance.LOW) })
        assertEquals("his own word lowers it", CommitmentPriority.Level.NORMAL, low.level)
    }

    @Test fun aLinkRaisesWhatOthersNeedAndMarksWhatWaits() {
        val needed = row("a1")
        val waiting = row("b2").with { it.copy(needs = setOf("a1")) }
        val ranked = CommitmentPriority.rank(listOf(waiting, needed), NOW).associateBy { it.row.id }
        assertTrue(CommitmentPriority.Reason.BLOCKS_OTHERS in ranked.getValue("a1").reasons)
        assertTrue(CommitmentPriority.Reason.BLOCKED in ranked.getValue("b2").reasons)
    }
}
