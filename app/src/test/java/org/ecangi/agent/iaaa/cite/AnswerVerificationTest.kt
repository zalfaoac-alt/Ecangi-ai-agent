package org.ecangi.agent.iaaa.cite

import org.junit.Assert.assertEquals
import org.junit.Test

class AnswerVerificationTest {
    @Test fun missingResearchCannotHideNumericClaimsInAChatEnvelope() {
        val raw = """{"mode":"chat","answer":"The city has 900 residents.","citations":[]}"""
        val unchecked = AnswerVerification.assemble(raw, emptyList(),
            emptyMap()) as ChatAnswerAssembler.Outcome.Verified
        val expected = AnswerVerification.assemble(raw, emptyList(), emptyMap(), expectResearch = true)
            as ChatAnswerAssembler.Outcome.Verified
        assertEquals(CitedAnswerVerifier.Status.PLAIN, unchecked.result.segments.single().status)
        assertEquals(CitedAnswerVerifier.Status.UNVERIFIED, expected.result.segments.single().status)
        assertEquals("uncited_number", expected.result.segments.single().reason)
    }
}
