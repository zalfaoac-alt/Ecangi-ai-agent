package org.ecangi.agent.visionaction

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class VisionActionProtocolTest {
    private val before = VisionEvidence("a".repeat(64), "Visible button")
    private val after = VisionEvidence("b".repeat(64), "Confirmation visible")
    private val action = TargetAction("com.example.app", "Save button", "Tap once")
    private fun proposed(): VisionActionProtocol = VisionActionProtocol("session-1").apply {
        captured(before)
        analyzed()
        propose(action)
    }

    @Test fun exactApprovalThenFreshVerification() {
        val protocol = proposed()
        protocol.decide(ActionApproval("session-1", before.digest, action, true))
        protocol.beginDispatch()
        protocol.executed(true)
        protocol.verified(after, true)
        assertEquals(VisionStage.VERIFIED, protocol.stage)
    }

    @Test fun rejectsMismatchedTargetAndSession() {
        val protocol = proposed()
        assertThrows(IllegalStateException::class.java) {
            protocol.decide(ActionApproval("wrong", before.digest, action, true))
        }
        assertThrows(IllegalStateException::class.java) {
            protocol.decide(ActionApproval("session-1", before.digest, action.copy(targetDescription = "Other"), true))
        }
        assertEquals(VisionStage.PROPOSED, protocol.stage)
    }

    @Test fun denialCannotExecute() {
        val protocol = proposed()
        protocol.decide(ActionApproval("session-1", before.digest, action, false))
        assertEquals(VisionStage.DENIED, protocol.stage)
        assertThrows(IllegalStateException::class.java) { protocol.beginDispatch()
        protocol.executed(true) }
    }

    @Test fun approvalCannotBeReused() {
        val protocol = proposed()
        val approval = ActionApproval("session-1", before.digest, action, true)
        protocol.decide(approval)
        assertThrows(IllegalStateException::class.java) { protocol.decide(approval) }
    }

    @Test fun staleScreenshotCannotVerify() {
        val protocol = proposed()
        protocol.decide(ActionApproval("session-1", before.digest, action, true))
        protocol.beginDispatch()
        protocol.executed(true)
        assertThrows(IllegalStateException::class.java) { protocol.verified(before, true) }
    }

    @Test fun failedVerificationIsNotSuccess() {
        val protocol = proposed()
        protocol.decide(ActionApproval("session-1", before.digest, action, true))
        protocol.beginDispatch()
        protocol.executed(true)
        protocol.verified(after, false)
        assertEquals(VisionStage.FAILED, protocol.stage)
    }

    @Test fun cannotExecuteBeforeApproval() {
        val protocol = proposed()
        assertThrows(IllegalStateException::class.java) { protocol.beginDispatch()
        protocol.executed(true) }
    }
}
