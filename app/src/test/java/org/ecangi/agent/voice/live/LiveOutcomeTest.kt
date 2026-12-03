package org.ecangi.agent.voice.live

import org.ecangi.agent.iaaa.AgentAnswer
import org.ecangi.agent.iaaa.AnswerSourceFlow
import org.ecangi.agent.iaaa.ProviderFailure
import org.ecangi.agent.iaaa.ToolExecutionRecord
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveOutcomeTest {
    private val prompt = "ابحث عن أسعار الكهرباء"
    private val goodSearch = """{"results":[{"title":"a"}]}"""

    @Test fun canonicalProviderFailureIsFailed() {
        assertTrue(LiveOutcome.failed(ProviderFailure.answer(prompt, 1, ProviderFailure.Kind.EMPTY), prompt))
    }

    @Test fun truncatedAnswerIsFailedEvenWithoutTools() {
        assertTrue(LiveOutcome.failed(AgentAnswer(AnswerSourceFlow.RESPONSE_TRUNCATED_MARKER, emptyList(), 1), prompt))
    }

    @Test fun plainAnswerWithoutToolsIsNotFailed() {
        assertFalse(LiveOutcome.failed(AgentAnswer("الجواب 42", emptyList(), 1), prompt))
    }

    @Test fun toolThatReturnedWithoutVerificationIsNotSuccess() {
        // execute() returned, but the output carries an error the verifier must reject
        val record = ToolExecutionRecord("1", "arithmetic", true, """{"error":"bad"}""")
        assertFalse(LiveOutcome.verifiedSuccess(record))
        assertTrue(LiveOutcome.failed(AgentAnswer("x", listOf(record), 1), prompt))
    }

    @Test fun recoveredDuplicateAfterVerifiedReadIsNotFailed() {
        val steps = listOf(
            ToolExecutionRecord("1", "web_search", true, goodSearch),
            ToolExecutionRecord("2", "web_search", false, "DUPLICATE_READ_CALL")
        )
        assertFalse(LiveOutcome.failed(AgentAnswer("الجواب من النتيجة الأولى", steps, 2), prompt))
    }

    @Test fun optionalDenialNextToVerifiedStepIsNotFailed() {
        val steps = listOf(
            ToolExecutionRecord("1", "web_search", true, goodSearch),
            ToolExecutionRecord("2", "save_to_file", false, "APPROVAL_REQUIRED_OR_DENIED")
        )
        assertFalse(LiveOutcome.failed(AgentAnswer("وجدت النتائج", steps, 2), prompt))
    }

    @Test fun allStepsUnverifiedIsFailed() {
        val steps = listOf(ToolExecutionRecord("1", "web_search", false, "APPROVAL_REQUIRED_OR_DENIED"))
        assertTrue(LiveOutcome.failed(AgentAnswer("لم أتمكن", steps, 1), prompt))
    }

    /** Audit: a write he asked for that failed fails the answer, even next to a verified read. */
    @Test fun aFailedWriteIsAFailureEvenNextToAVerifiedRead() {
        val steps = listOf(
            ToolExecutionRecord("1", "web_search", true, goodSearch),
            ToolExecutionRecord("2", "save_to_file", true, """{"error":"disk full"}""")
        )
        assertTrue(LiveOutcome.failed(AgentAnswer("وجدت النتائج", steps, 2), prompt))
    }
}
