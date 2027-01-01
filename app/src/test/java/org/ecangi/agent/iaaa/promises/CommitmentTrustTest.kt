package org.ecangi.agent.iaaa.promises

import org.ecangi.agent.iaaa.promises.CommitmentFixtures.NOW
import org.ecangi.agent.iaaa.promises.CommitmentFixtures.proof
import org.ecangi.agent.iaaa.promises.CommitmentFixtures.row
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CommitmentTrustTest {
    private fun closed(id: String, by: CommitmentActor = CommitmentActor.EVIDENCE) = CommitmentLifecycle.apply(row(id),
        CommitmentLifecycle.Move(CommitmentStage.FULFILLED, by, NOW, proof()))

    private fun undone(id: String) =
        CommitmentOwner.decide(closed(id), CommitmentOwner.Decision(CommitmentOwner.Action.REOPEN, NOW + 1))

    @Test fun twoCorrectionsMakeItAskAgain() {
        assertFalse(CommitmentTrust.careful(emptyList()))
        assertFalse("one correction can be a change of mind", CommitmentTrust.careful(listOf(undone("a1"))))
        assertTrue(CommitmentTrust.careful(listOf(undone("a1"), undone("b2"), closed("c3"))))
    }

    @Test fun acceptedConclusionsEarnTheTrustBack() {
        val later = (1..9).map { closed("ok$it", CommitmentActor.OWNER) }
        assertFalse(CommitmentTrust.careful(listOf(undone("a1"), undone("b2")) + later))
    }

    @Test fun hisOwnChangeOfMindIsNotAnError() {
        val his = listOf("a1", "b2", "c3").map {
            CommitmentOwner.decide(CommitmentOwner.decide(row(it),
                CommitmentOwner.Decision(CommitmentOwner.Action.DONE, NOW)),
                CommitmentOwner.Decision(CommitmentOwner.Action.REOPEN, NOW + 1))
        }
        assertFalse(CommitmentTrust.careful(his))
    }
}
