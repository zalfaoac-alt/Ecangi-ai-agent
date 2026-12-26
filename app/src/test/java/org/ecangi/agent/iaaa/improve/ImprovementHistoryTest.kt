package org.ecangi.agent.iaaa.improve

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class ImprovementHistoryTest {
    private val base = StrategySettings(1, 1, 90)
    private val next = StrategySettings(2, 2, 90)
    private val evidence = "a".repeat(64)
    private val noApproval = HistoryApproval { _, _, _ -> false }
    private val testApproval = HistoryApproval { reviewer, digest, proof ->
        reviewer == "independent" && proof == "test-proof:$digest"
    }

    @Test fun proposalIsNotAcceptanceAndApprovalBindsExactDigest() {
        val history = ImprovementHistory.initialize(base)
        val reserved = history.reserve(evidence, 1)!!
        val proposed = reserved.propose(next, "b".repeat(64), "dot", 2)!!
        assertEquals(base, proposed.active())
        assertNull(proposed.accept("independent", "invalid", noApproval, 3))
        assertNull(proposed.accept("dot", "test-proof:${proposed.anchor.head}", testApproval, 3))
        assertNull(proposed.accept("independent", "test-proof:${reserved.anchor.head}", testApproval, 3))
        val accepted = proposed.accept("independent", "test-proof:${proposed.anchor.head}", testApproval, 3)!!
        assertEquals(next, accepted.active())
    }

    @Test fun declineIsAuthenticatedAndReopensSearchWithoutChangingActive() {
        val proposal = ImprovementHistory.initialize(base).reserve(evidence, 1)!!
            .propose(next, "b".repeat(64), "dot", 2)!!
        assertNull(proposal.decline("dot", "test-proof:${proposal.declineDigest()}", testApproval, 3))
        assertNull(proposal.decline("independent", "test-proof:${proposal.anchor.head}", testApproval, 3))
        val declined = proposal.decline("independent", "test-proof:${proposal.declineDigest()}", testApproval, 3)!!
        assertEquals(base, declined.active())
        assertEquals(ImprovementHistory.Kind.DECLINED, declined.records.last().kind)
        val restored = ImprovementHistory.restore(declined.records, declined.anchor)!!
        assertNotNull(restored.reserve("c".repeat(64), 4))
    }

    @Test fun missingAlteredAndTruncatedRecordsCannotBeRestoredAgainstAnchor() {
        val initial = ImprovementHistory.initialize(base)
        val reserved = initial.reserve(evidence, 1)!!
        val proposal = reserved.propose(next, "b".repeat(64), "dot", 2)!!
        assertNotNull(ImprovementHistory.restore(proposal.records, proposal.anchor))
        assertNull(ImprovementHistory.restore(proposal.records.dropLast(1), proposal.anchor))
        assertNull(ImprovementHistory.restore(proposal.records.drop(1), proposal.anchor))
        val changed = proposal.records.toMutableList()
        changed[1] = changed[1].copy(timestamp = 3)
        assertNull(ImprovementHistory.restore(changed, proposal.anchor))
    }

    @Test fun reservationCannotBeReplayedAfterReloadAndRollbackRequiresApproval() {
        val initial = ImprovementHistory.initialize(base)
        val reserved = initial.reserve(evidence, 1)!!
        val reloaded = ImprovementHistory.restore(reserved.records, reserved.anchor)!!
        assertNull(reloaded.reserve(evidence, 2))
        val proposed = reloaded.propose(next, "b".repeat(64), "dot", 2)!!
        val accepted = proposed.accept("independent", "test-proof:${proposed.anchor.head}", testApproval, 3)!!
        val rollbackDigest = accepted.rollbackDigest(initial.anchor.head)
        assertNull(accepted.rollback(initial.anchor.head, "independent", "x", noApproval, 4))
        val back = accepted.rollback(initial.anchor.head, "independent", "test-proof:$rollbackDigest",
            testApproval, 4)!!
        assertEquals(base, back.active())
        assertEquals(accepted.records.size + 1, back.records.size)
        assertEquals(accepted.records, back.records.dropLast(1))
    }

    @Test fun overlappingHoldoutManifestsCannotBeReusedAfterReload() {
        val first = ImprovementHistory.initialize(base)
            .reserveTasks(setOf("a".repeat(64), "b".repeat(64)), 1)!!
        val reloaded = ImprovementHistory.restore(first.records, first.anchor)!!
        assertNull(reloaded.reserveTasks(setOf("b".repeat(64), "c".repeat(64)), 2))
        assertNotNull(reloaded.reserveTasks(setOf("c".repeat(64)), 2))
    }

    @Test fun interruptedReservationLeavesAcceptedBaselineAndCannotBeReused() {
        val history = ImprovementHistory.initialize(base).reserve(evidence, 1)!!
        assertEquals(base, history.active())
        assertNull(history.reserve(evidence, 2))
        assertNull(history.accept("independent", "test-proof:${history.anchor.head}", testApproval, 2))
    }
}
