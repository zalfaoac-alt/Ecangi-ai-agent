package org.ecangi.agent

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class CoreRootCauseRegressionTest {
    @Test fun greetingHasNoDeferredToolsAndIsFastEligible() {
        assertTrue(FastPathPolicy.eligible("مرحبا", null, emptySet()))
        assertFalse(FastPathPolicy.eligible("مرحبا", null, setOf("send_sms")))
    }

    @Test fun fencedJsonIsCanonicalized() {
        val response = CentralResponseParser.parse("```json\n{\"type\":\"final\",\"answer\":\"مرحبا\"}\n```")
        assertEquals("مرحبا", AgentDecision.parse(requireNotNull(response)).answer)
    }

    @Test fun ordinaryProseWithToolWordsIsNotRejected() {
        val response = CentralResponseParser.parse("The tool can execute arithmetic.")
        assertEquals("The tool can execute arithmetic.", AgentDecision.parse(requireNotNull(response)).answer)
    }

    @Test fun malformedToolIsNotConvertedIntoProse() {
        assertNull(CentralResponseParser.parse("""{"type":"tool","tool":"send_sms"}"""))
    }

    @Test fun malformedJsonIsNotConvertedIntoProse() {
        assertNull(CentralResponseParser.parse("""{"type":"final","answer":"""))
    }

    @Test fun analyzerAndWriterIllegalStateDegrade() = runBlocking {
        fun role(name: String, action: () -> String) = object : AgentRole {
            override val roleName = name
            override suspend fun execute(context: SwarmContext) = action()
        }
        val swarm = SwarmCoordinator(
            role("Researcher") { "available evidence" },
            role("Analyzer") { throw IllegalStateException("Invalid DeepSeek response contract") },
            role("Writer") { throw IllegalStateException("Invalid DeepSeek response contract") })
        val result = swarm.run("Research a topic")
        assertEquals("available evidence", result.draft)
    }
}
