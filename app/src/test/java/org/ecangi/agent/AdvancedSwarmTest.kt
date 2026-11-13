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
    @Test fun reviewerResponseRejectsMalformedAndMissingFeedback() = runBlocking {
        val bad = object : ChatTransport {
            override fun ask(key: String, turns: JSONArray) =
                """{"verdict":"revise","feedback":""}"""
        }
        try {
            ResponseVerifier(bad, "key").verify(SwarmContext("goal", "r", "a", "d"))
            fail("Verifier cannot reject without reasons")
        } catch (_: IllegalArgumentException) {}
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
