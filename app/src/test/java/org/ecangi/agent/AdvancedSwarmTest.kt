package org.ecangi.agent

import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

class AdvancedSwarmTest {
    private fun role(name: String, block: suspend (SwarmContext) -> String) = object : AgentRole {
        override val roleName = name
        override suspend fun execute(context: SwarmContext) = block(context)
    }
    private class FakeStore : SwarmCheckpointStore {
        val data = mutableMapOf<String, SwarmCheckpointEntity>()
        override suspend fun load(taskId: String) = data[taskId]
        override suspend fun save(entity: SwarmCheckpointEntity) { data[entity.taskId] = entity }
    }
    @Test fun verifierRejectsTwiceAndWriterIncorporatesFeedback() = runBlocking {
        val store = FakeStore()
        var writes = 0
        var reviews = 0
        val coordinator = SwarmCoordinator(
            role("Researcher") { "evidence" },
            role("Analyzer") { "analysis" },
            role("Writer") {
                writes++
                if (writes > 1) assertTrue(it.feedback.contains("unsupported"))
                "draft-$writes"
            },
            object : DraftVerifier {
                override suspend fun verify(context: SwarmContext): VerificationResult {
                    reviews++
                    return if (reviews < 3) VerificationResult(false, "unsupported claim")
                        else VerificationResult(true, "")
                }
            }, store)
        val final = coordinator.run("goal", "task-one")
        assertEquals(3, writes)
        assertEquals(3, reviews)
        assertEquals("draft-3", final.draft)
        assertEquals("VERIFIED", store.data.getValue("task-one").stage)
        assertEquals(2, store.data.getValue("task-one").revisionCount)
    }
    @Test fun verifierFailsClosedAfterTwoRevisions() = runBlocking {
        var writes = 0
        val coordinator = SwarmCoordinator(
            role("Researcher") { "research" },
            role("Analyzer") { "analysis" },
            role("Writer") { writes++; "draft-$writes" },
            object : DraftVerifier {
                override suspend fun verify(context: SwarmContext) =
                    VerificationResult(false, "unsubstantiated")
            })
        try { coordinator.run("goal"); fail("Must reject unverified work") }
        catch (_: VerificationRejectedException) {}
        assertEquals(3, writes)
    }
    @Test fun networkFailureAfterResearchResumesFromSavedResearch() = runBlocking {
        val store = FakeStore()
        var researchCalls = 0
        var analyzerCalls = 0
        val coordinator = SwarmCoordinator(
            role("Researcher") { researchCalls++; "facts" },
            role("Analyzer") {
                analyzerCalls++
                if (analyzerCalls == 1) throw IOException("connection dropped")
                "analysis"
            },
            role("Writer") { "draft" }, checkpointStorePlaceholder(), store)
        try { coordinator.run("goal", "task-two"); fail("Simulated failure required") }
        catch (_: IOException) {}
        assertEquals("RESEARCHED", store.data.getValue("task-two").stage)
        assertEquals("draft", coordinator.run("goal", "task-two").draft)
        assertEquals(1, researchCalls)
        assertEquals(2, analyzerCalls)
    }
    private fun checkpointStorePlaceholder(): DraftVerifier? = null

    @Test fun checkpointGoalCannotBeSilentlyChanged() = runBlocking {
        val store = FakeStore()
        store.save(SwarmCheckpointEntity("task", "previous goal", "r", "a", "d", "", 0,
            "DRAFTED", 1))
        val role = role("NoCalls") { fail("Should not run"); "" }
        try { SwarmCoordinator(role, role, role, null, store).run("other goal", "task"); fail("Expected rejection") }
        catch (_: IllegalArgumentException) {}
    }
    @Test fun reviewerMissingFeedbackFailsClosedWithoutCrashing() = runBlocking {
        val bad = object : ChatTransport {
            override fun ask(key: String, turns: JSONArray) =
                """{"verdict":"revise","feedback":""}"""
        }
        val decision = ResponseVerifier(bad, "key").verify(SwarmContext("goal", "r", "a", "d"))
        assertFalse(decision.accepted)
        assertTrue(decision.feedback.isNotBlank())
    }

    @Test fun verboseVerifierResponsesAreParsedWithoutFalseApproval() = runBlocking {
        val responses = listOf(
            """{"type":"final","answer":"PASS - the claims are supported."}""",
            "After reviewing the evidence, my verdict is PASS.",
            """{"type":"final","answer":"REVISE: unsupported numbers"}""",
            """{"type":"final","answer":"PASS or REVISE"}""",
            """{"type":"final","answer":"I do not PASS this draft."}""",
            """{"type":"tool","tool":"send_sms","answer":"PASS"}""",
            """{"type":"final","answer":"The claims might be okay"}""",
            "Unexpected explanation without a verdict",
            """{"type":"final","answer":"REVISE"}"""
        )
        var index = 0
        val transport = object : ChatTransport {
            override fun ask(key: String, turns: JSONArray): String = responses[index++]
        }
        val verifier = ResponseVerifier(transport, "key")
        val context = SwarmContext("goal", "research", "analysis", "draft")
        assertTrue(verifier.verify(context).accepted)
        assertTrue(verifier.verify(context).accepted)
        val rejected = verifier.verify(context)
        assertFalse(rejected.accepted)
        assertEquals("unsupported numbers", rejected.feedback)
        repeat(6) {
            val decision = verifier.verify(context)
            assertFalse(decision.accepted)
            assertTrue(decision.feedback.isNotBlank())
        }
        assertEquals(responses.size, index)
    }

    @Test fun verifierPromptRestrictsVerdictAndPreservesJsonTransportContract() = runBlocking {
        val transport = object : ChatTransport {
            override fun ask(key: String, turns: JSONArray): String {
                val systemPrompt = turns.getJSONObject(0).getString("content")
                assertTrue(systemPrompt.contains("single word PASS or REVISE"))
                assertTrue(systemPrompt.contains("Do not include any other text or explanation"))
                assertTrue(systemPrompt.contains("""{"type":"final","answer":"PASS"}"""))
                return """{"type":"final","answer":"PASS"}"""
            }
        }
        assertTrue(ResponseVerifier(transport, "key").verify(SwarmContext("goal")).accepted)
    }
    @Test fun initialNetworkFailureCanResumeWithoutSideEffects() = runBlocking {
        val store = FakeStore()
        var researchCalls = 0
        val coordinator = SwarmCoordinator(
            role("Researcher") {
                researchCalls++
                if (researchCalls == 1) throw IOException("network")
                "research"
            }, role("Analyzer") { "analysis" }, role("Writer") { "draft" },
            null, store)
        try { coordinator.run("goal", "initial-task"); fail("Expected IO") }
        catch (_: IOException) {}
        assertEquals("INIT", store.data.getValue("initial-task").stage)
        assertEquals("draft", coordinator.run("goal", "initial-task").draft)
        assertEquals(2, researchCalls)
    }
    @Test fun verifierUsesProductionFinalResponseContract() = runBlocking {
        var calls = 0
        val transport = object : ChatTransport {
            override fun ask(key: String, turns: JSONArray): String {
                calls++
                val answer = if (calls == 1) "REVISE: unsupported number" else "PASS"
                val response = org.json.JSONObject().put("type", "final")
                    .put("answer", answer).toString()
                assertTrue(ProviderRoutingPolicy.isAgentResponseValid(response))
                assertTrue(turns.toString().contains("verifier").not() ||
                    turns.toString().contains("independent critical reviewer"))
                return response
            }
        }
        val verifier = ResponseVerifier(transport, "key")
        val context = SwarmContext("goal", "research", "analysis", "draft")
        assertEquals("unsupported number", verifier.verify(context).feedback)
        assertTrue(verifier.verify(context).accepted)
        assertEquals(2, calls)
    }

    @Test fun safeStageBoundaryNeverIncludesToolHandoff() {
        assertTrue(SafeSwarmStages.canResume("INIT"))
        assertTrue(SafeSwarmStages.canResume("RESEARCHED"))
        assertTrue(SafeSwarmStages.canResume("ANALYZED"))
        assertTrue(SafeSwarmStages.canResume("REVISING"))
        assertFalse(SafeSwarmStages.canResume("TOOL_HANDOFF"))
        assertFalse(SafeSwarmStages.canResume(""))
    }
}
