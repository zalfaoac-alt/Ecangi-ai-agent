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
    @Test fun extraMetadataInFinalResponseIsAcceptedAndCanonical() {
        val raw = """{"type":"final","answer":"ثلاث فوائد","reasoning":"private metadata","confidence":0.8}"""
        val normalized = requireNotNull(CentralResponseParser.parse(raw))
        assertEquals("ثلاث فوائد", AgentDecision.parse(normalized).answer)
        assertFalse(normalized.contains("reasoning"))
        assertEquals("ثلاث فوائد", AgentDecision.parse("""{"answer":"ثلاث فوائد"}""").answer)
    }

    @Test fun toolShapedObjectCannotBeLaunderedIntoFinal() {
        assertNull(CentralResponseParser.parse("""{"type":"final","answer":"done","tool":"send_sms","arguments":{}}"""))
        assertNull(CentralResponseParser.parse("""{"answer":"done","tool_calls":[]}"""))
    }

    @Test fun researcherContractErrorDegradesButNetworkFailureDoesNot() = runBlocking {
        fun role(name: String, action: () -> String) = object : AgentRole {
            override val roleName = name
            override suspend fun execute(context: SwarmContext) = action()
        }
        val result = SwarmCoordinator(
            role("Researcher") { throw IllegalStateException("Invalid DeepSeek response contract") },
            role("Analyzer") { "analysis" },
            role("Writer") { "grounded draft" }).run("Summarize a topic")
        assertEquals("grounded draft", result.draft)
        try {
            SwarmCoordinator(
                role("Researcher") { throw java.io.IOException("network") },
                role("Analyzer") { "analysis" }, role("Writer") { "draft" }).run("Summarize")
            fail("Network failures must not be disguised as successful research")
        } catch (_: java.io.IOException) { }
    }

}
