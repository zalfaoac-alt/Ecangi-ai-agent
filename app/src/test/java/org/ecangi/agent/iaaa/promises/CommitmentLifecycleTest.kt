package org.ecangi.agent.iaaa.promises

import org.ecangi.agent.iaaa.promises.CommitmentFixtures.NOW
import org.ecangi.agent.iaaa.promises.CommitmentFixtures.TODAY
import org.ecangi.agent.iaaa.promises.CommitmentFixtures.proof
import org.ecangi.agent.iaaa.promises.CommitmentFixtures.row
import org.ecangi.agent.iaaa.promises.CommitmentFixtures.with
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class CommitmentLifecycleTest {
    private fun move(stage: CommitmentStage, by: CommitmentActor, proof: CommitmentProof? = null) =
        CommitmentLifecycle.Move(stage, by, NOW, proof)

    @Test fun anOlderRowKeepsItsMeaningAndIsNotRewrittenAsConfirmed() {
        val old = row("a1").copy(track = null)
        assertEquals(CommitmentStage.ACTIVE, CommitmentLifecycle.trackOf(old).stage)
        assertEquals(CommitmentGrounding.PROBABLE, CommitmentLifecycle.trackOf(old).grounding)
        assertEquals(CommitmentStage.WAITING,
            CommitmentLifecycle.trackOf(old.copy(kind = PromiseKind.OWED_TO_OWNER)).stage)
        assertEquals(CommitmentStage.PROPOSED, CommitmentLifecycle.trackOf(old.copy(needsReview = true)).stage)
        assertEquals(CommitmentStage.FULFILLED,
            CommitmentLifecycle.trackOf(old.copy(status = PromiseStatus.DONE)).stage)
        assertEquals(CommitmentStage.DISMISSED,
            CommitmentLifecycle.trackOf(old.copy(status = PromiseStatus.DISMISSED)).stage)
    }

    @Test fun evidenceNeedsAProofAndNeverReopensWhatIsFinished() {
        val open = row("a1")
        assertSame(open, CommitmentLifecycle.apply(open, move(CommitmentStage.FULFILLED, CommitmentActor.EVIDENCE)))
        val done = CommitmentLifecycle.apply(open, move(CommitmentStage.FULFILLED, CommitmentActor.EVIDENCE, proof()))
        assertEquals(PromiseStatus.DONE, done.status)
        assertEquals("Received, thank you.", done.track?.history?.single()?.proof?.quote)
        assertEquals(2, done.track?.version)
        assertSame(done,
            CommitmentLifecycle.apply(done, move(CommitmentStage.PARTIAL, CommitmentActor.EVIDENCE, proof())))
        val again = CommitmentLifecycle.apply(done, move(CommitmentStage.ACTIVE, CommitmentActor.OWNER))
        assertEquals(PromiseStatus.OPEN, again.status)
        assertEquals(CommitmentGrounding.CONFIRMED, again.track?.grounding)
        assertEquals(2, again.track?.history?.size)
    }

    @Test fun aDatedCommitmentTurnsOverdueOnlyTheDayAfter() {
        assertEquals(CommitmentStage.ACTIVE, CommitmentLifecycle.tick(row("a1", due = TODAY), NOW).track?.stage)
        val late = CommitmentLifecycle.tick(row("a1", due = TODAY.minusDays(1)), NOW)
        assertEquals(CommitmentStage.OVERDUE, late.track?.stage)
        assertEquals(CommitmentActor.ENGINE, late.track?.history?.single()?.by)
        assertEquals(late, CommitmentLifecycle.tick(late, NOW))
        val conditional = row("a1", due = TODAY.minusDays(1)).with { it.copy(stage = CommitmentStage.CONDITIONAL) }
        assertEquals(conditional, CommitmentLifecycle.tick(conditional, NOW))
        assertTrue(CommitmentLifecycle.tick(row("a1").copy(track = null), NOW).track != null)
    }

    @Test fun theNextRoundIsAlwaysInTheFuture() {
        fun repeating(repeat: CommitmentRepeat, due: LocalDate?) =
            row("a1", due = due).with { it.copy(timing = it.timing.copy(repeat = repeat)) }
        assertEquals(LocalDate.of(2026, 12, 25),
            CommitmentLifecycle.nextRound(repeating(CommitmentRepeat.DAILY, TODAY.minusDays(9)), TODAY))
        assertEquals(LocalDate.of(2026, 12, 31),
            CommitmentLifecycle.nextRound(repeating(CommitmentRepeat.WEEKLY, TODAY), TODAY))
        assertEquals(LocalDate.of(2027, 1, 24),
            CommitmentLifecycle.nextRound(repeating(CommitmentRepeat.MONTHLY, TODAY), TODAY))
        assertNull(CommitmentLifecycle.nextRound(repeating(CommitmentRepeat.NONE, TODAY), TODAY))
        assertNull(CommitmentLifecycle.nextRound(repeating(CommitmentRepeat.DAILY, null), TODAY))
    }

    @Test fun aLongHistoryKeepsItsBeginningAndItsNewestChanges() {
        var current = row("a1")
        repeat(CommitmentLifecycle.MAX_HISTORY + 20) {
            val stage = if (it % 2 == 0) CommitmentStage.PARTIAL else CommitmentStage.ACTIVE
            current = CommitmentLifecycle.apply(current, move(stage, CommitmentActor.OWNER))
        }
        val history = checkNotNull(current.track).history
        assertEquals(CommitmentLifecycle.MAX_HISTORY, history.size)
        assertEquals(2, history.first().version)
        assertEquals(current.track?.version, history.last().version)
    }
}
