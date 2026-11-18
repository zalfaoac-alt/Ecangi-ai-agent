package org.ecangi.agent.cognitive

import org.ecangi.agent.iaaa.AgentAnswer
import org.ecangi.agent.iaaa.ToolExecutionRecord
import org.junit.Assert.*
import org.junit.Test

class CognitiveResultAuditorTest {
    @Test fun textOnlyIsNotReportedAsExecuted() {
        val result = CognitiveResultAuditor.assess(AgentAnswer("Here is a proposed plan", emptyList(), 1))
        assertEquals(CognitiveOutcome.REPORTED, result.outcome)
        assertEquals(0, result.successfulCalls)
    }
    @Test fun oneSuccessfulToolIsNotCalledVerified() {
        val answer = AgentAnswer("Tool output", listOf(ToolExecutionRecord("1", "web_search", true, "{}")), 2)
        assertEquals(CognitiveOutcome.EXECUTED_UNVERIFIED, CognitiveResultAuditor.assess(answer).outcome)
        assertTrue(CognitiveResultAuditor.report(answer).contains("NOT PERFORMED"))
    }
    @Test fun mixedToolFailuresStayPartial() {
        val answer = AgentAnswer("Partial answer", listOf(
            ToolExecutionRecord("1", "clock", true, "{}"),
            ToolExecutionRecord("2", "save_to_file", false, "APPROVAL_DENIED")), 2)
        val receipt = CognitiveResultAuditor.assess(answer)
        assertEquals(CognitiveOutcome.PARTIALLY_EXECUTED, receipt.outcome)
        assertEquals(1, receipt.successfulCalls)
        assertEquals(1, receipt.failedCalls)
    }
    @Test fun failedOnlyIsNotSuccess() {
        val answer = AgentAnswer("Failed", listOf(ToolExecutionRecord("1", "list_files", false, "NOT_GRANTED")), 1)
        assertEquals(CognitiveOutcome.TOOL_FAILED, CognitiveResultAuditor.assess(answer).outcome)
    }
}
