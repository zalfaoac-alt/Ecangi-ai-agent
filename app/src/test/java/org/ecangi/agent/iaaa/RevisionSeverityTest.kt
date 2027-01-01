package org.ecangi.agent.iaaa

import org.ecangi.agent.iaaa.cite.CitedAnswerVerifier
import org.ecangi.agent.iaaa.cite.CitedAnswerVerifier.Status
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** C5 Batch 2, AUD-05 (helper level): one severe error is revised whatever the share; minor ones keep the 10% rule. */
class RevisionSeverityTest {
    private fun result(failing: CitedAnswerVerifier.Segment) =
        CitedAnswerVerifier.Result(CitedAnswerVerifier.Mode.RESEARCH,
        List(19) { CitedAnswerVerifier.Segment("Fact $it [1].", Status.SUPPORTED, listOf(1), null) } + failing,
        emptyMap(), emptyMap())

    @Test fun oneSevereErrorInTwentyIsRevised() {
        val request = RevisionRound.request(result(CitedAnswerVerifier.Segment("Exports rose [2].", Status.UNVERIFIED,
            listOf(2), "contradicted_by_source")))
        assertNotNull(request)
        assertTrue(request!!.contains("the quote states the opposite"))
    }

    @Test fun oneMinorGapInTwentyKeepsTheThreshold() {
        assertNull(RevisionRound.request(result(CitedAnswerVerifier.Segment("About 5 people [2].", Status.UNVERIFIED,
            listOf(2), "support_not_established"))))
    }
}
