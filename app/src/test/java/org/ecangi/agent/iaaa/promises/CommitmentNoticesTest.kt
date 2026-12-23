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
import java.time.LocalDate

class CommitmentNoticesTest {
    private val settings = CommitmentSettings()
    private fun kind(row: PromiseRecord, now: Long = NOW, chosen: CommitmentSettings = settings) =
        CommitmentNotices.plan(listOf(row), chosen, now).singleOrNull()?.kind

    @Test fun oneMissedDateSpeaksThreeTimesAtMost() {
        var current = row("a1", due = TODAY)
        val said = (0L..30L).mapNotNull { day ->
            val now = NOW + day * DAY
            val notices = CommitmentNotices.plan(listOf(current), settings, now)
            current = CommitmentNotices.delivered(listOf(current), notices, now).single()
            notices.singleOrNull()?.kind
        }
        assertEquals(listOf(CommitmentNotices.Kind.DUE_TODAY, CommitmentNotices.Kind.OVERDUE,
            CommitmentNotices.Kind.STILL_OVERDUE, CommitmentNotices.Kind.LONG_OVERDUE), said)
        val calm = settings.copy(escalate = false)
        assertEquals(CommitmentNotices.Kind.OVERDUE, kind(row("a1", due = TODAY.minusDays(20)), chosen = calm))
    }

    @Test fun finishedSnoozedAndConditionalOnesAreSilent() {
        assertEquals(null, kind(row("a1", due = TODAY).copy(status = PromiseStatus.DONE)))
        assertEquals(null, kind(row("a1", due = TODAY).with { it.copy(snoozedUntil = NOW + DAY) }))
        assertEquals(null, kind(row("a1", due = TODAY).with { it.copy(stage = CommitmentStage.CONDITIONAL) }))
        assertEquals(null, kind(row("a1", due = TODAY.plusDays(5))))
        assertEquals(CommitmentNotices.Kind.DUE_SOON,
            kind(row("a1", due = TODAY.plusDays(5)), chosen = settings.copy(daysBefore = 7)))
    }

    @Test fun newFindingsChangesAndLongSilenceAskForHim() {
        val new = row("a1").with { it.copy(stage = CommitmentStage.PROPOSED) }
        assertEquals(CommitmentNotices.Kind.NEW_FOUND, kind(new))
        val changed = row("a1").with {
            it.copy(suggestion = CommitmentSuggestion(CommitmentStage.FULFILLED, proof(), null))
        }
        assertEquals(CommitmentNotices.Kind.CHANGE_FOUND, kind(changed))
        val silent = row("a1", PromiseKind.OWED_TO_OWNER)
        assertEquals(null, kind(silent))
        assertEquals(CommitmentNotices.Kind.NO_ANSWER, kind(silent, NOW + 7 * DAY))
        assertEquals("his own undated promise is not the other side's silence", null, kind(row("a1"), NOW + 7 * DAY))
    }

    @Test fun aNewDateSpeaksAgainAndOldMarksAreDropped() {
        val told = CommitmentNotices.delivered(listOf(row("a1", due = TODAY), row("b2")),
            CommitmentNotices.plan(listOf(row("a1", due = TODAY)), settings, NOW), NOW)
        assertEquals(setOf("DUE_TODAY:2026-12-24"), told.first().track?.alerts?.keys)
        assertEquals(row("b2"), told.last())
        val moved = told.first().copy(due = LocalDate.of(2026, 12, 25))
        assertEquals(CommitmentNotices.Kind.DUE_SOON, kind(moved))
        val next = CommitmentNotices.plan(listOf(moved), settings, NOW)
        val again = CommitmentNotices.delivered(listOf(moved), next, NOW)
        assertTrue(checkNotNull(again.single().track).alerts.keys.none { "2026-12-24" in it })
    }
}
