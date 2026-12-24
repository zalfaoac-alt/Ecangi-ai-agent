package org.ecangi.agent.iaaa.promises

import org.ecangi.agent.iaaa.promises.CommitmentFixtures.DAY
import org.ecangi.agent.iaaa.promises.CommitmentFixtures.NOW
import org.ecangi.agent.iaaa.promises.CommitmentFixtures.TODAY
import org.ecangi.agent.iaaa.promises.CommitmentFixtures.proof
import org.ecangi.agent.iaaa.promises.CommitmentFixtures.row
import org.ecangi.agent.iaaa.promises.CommitmentFixtures.with
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CommitmentOwnerTest {
    private fun PromiseRecord.told(action: CommitmentOwner.Action) =
        CommitmentOwner.decide(this, CommitmentOwner.Decision(action, NOW))

    @Test fun everyPlainDecisionLandsOnItsOwnStage() {
        val expected = mapOf(
            CommitmentOwner.Action.DONE to CommitmentStage.FULFILLED,
            CommitmentOwner.Action.PARTIAL to CommitmentStage.PARTIAL,
            CommitmentOwner.Action.CANCELLED to CommitmentStage.CANCELLED,
            CommitmentOwner.Action.DISPUTED to CommitmentStage.DISPUTED,
            CommitmentOwner.Action.NOT_A_COMMITMENT to CommitmentStage.DISMISSED,
            CommitmentOwner.Action.CONFIRM to CommitmentStage.ACTIVE)
        expected.forEach { (action, stage) ->
            val after = row("a1").told(action)
            assertEquals(stage, after.track?.stage)
            assertEquals(CommitmentGrounding.CONFIRMED, after.track?.grounding)
            assertEquals(CommitmentActor.OWNER, after.track?.history?.last()?.by)
        }
    }

    @Test fun aNewDateMovesTheDeadlineAndCountsAsPostponed() {
        val moved = CommitmentOwner.decide(row("a1", due = TODAY),
            CommitmentOwner.Decision(CommitmentOwner.Action.NEW_DATE, NOW, TODAY.plusDays(4)))
        assertEquals(TODAY.plusDays(4), moved.due)
        assertEquals(CommitmentStage.RENEGOTIATED, moved.track?.stage)
        assertEquals(1, moved.track?.postponed)
        assertNull(moved.evidenceDate)
    }

    @Test fun snoozeAndImportanceTouchNothingElse() {
        val alerted = row("a1", due = TODAY).with { it.copy(alerts = mapOf("DUE_TODAY:2026-12-24" to NOW)) }
        val snoozed = alerted.told(CommitmentOwner.Action.SNOOZE)
        assertEquals(NOW + DAY, snoozed.track?.snoozedUntil)
        assertTrue("it speaks again after the snooze", checkNotNull(snoozed.track).alerts.isEmpty())
        assertEquals(PromiseStatus.OPEN, snoozed.status)
        assertEquals(CommitmentImportance.HIGH, row("a1").told(CommitmentOwner.Action.IMPORTANT).track?.importance)
        assertEquals(CommitmentImportance.LOW, row("a1").told(CommitmentOwner.Action.NOT_IMPORTANT).track?.importance)
    }

    @Test fun aSuggestionChangesTheRecordOnlyWhenHeAcceptsIt() {
        val asked = row("a1").with {
            it.copy(suggestion = CommitmentSuggestion(CommitmentStage.FULFILLED, proof(), null))
        }
        val accepted = asked.told(CommitmentOwner.Action.ACCEPT_SUGGESTION)
        assertEquals(PromiseStatus.DONE, accepted.status)
        assertEquals("message_b2", accepted.track?.history?.last()?.proof?.messageId)
        assertNull(accepted.track?.suggestion)
        val refused = asked.told(CommitmentOwner.Action.REJECT_SUGGESTION)
        assertEquals(PromiseStatus.OPEN, refused.status)
        assertNull(refused.track?.suggestion)
        assertEquals(row("a1"), row("a1").told(CommitmentOwner.Action.ACCEPT_SUGGESTION))
    }

    @Test fun theWrongSideIsTurnedAndARepeatingOneOpensItsNextRound() {
        val turned = row("a1").told(CommitmentOwner.Action.WRONG_SIDE)
        assertEquals(PromiseKind.OWED_TO_OWNER, turned.kind)
        assertEquals(CommitmentStage.WAITING, turned.track?.stage)
        val weekly = row("a1", due = TODAY).with {
            it.copy(timing = it.timing.copy(repeat = CommitmentRepeat.WEEKLY))
        }.told(CommitmentOwner.Action.DONE)
        assertEquals(PromiseStatus.OPEN, weekly.status)
        assertEquals(TODAY.plusDays(7), weekly.due)
        assertEquals(listOf(CommitmentStage.FULFILLED, CommitmentStage.ACTIVE), weekly.track?.history?.map { it.stage })
    }
}
