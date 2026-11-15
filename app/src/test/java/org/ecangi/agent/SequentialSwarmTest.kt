package org.ecangi.agent

import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Test

class SequentialSwarmTest {
    private class FakeRole(override val roleName: String, val work: (SwarmContext) -> String) : AgentRole {
        override suspend fun execute(context: SwarmContext) = work(context)
    }
    @Test fun rolesRunInOrderAndPassOutputs() = runBlocking {
        val calls = mutableListOf<String>()
        val swarm = SwarmCoordinator(
            FakeRole("Researcher") { calls.add("research"); assertEquals("", it.analysis); "facts" },
            FakeRole("Analyzer") { calls.add("analyze"); assertEquals("facts", it.research); "reasoning" },
            FakeRole("Writer") { calls.add("write"); assertEquals("reasoning", it.analysis); "draft" })
        assertEquals("draft", swarm.run("goal").draft)
        assertEquals(listOf("research", "analyze", "write"), calls)
    }
    @Test fun failureStopsSubsequentRoles() = runBlocking {
        var called = false
        val swarm = SwarmCoordinator(FakeRole("Researcher") { throw IllegalStateException("failed") },
            FakeRole("Analyzer") { called = true; "analysis" }, FakeRole("Writer") { called = true; "draft" })
        try { swarm.run("goal"); fail("Expected failure") } catch (_: IllegalStateException) {}
        assertFalse(called)
    }
    @Test fun malformedAnalyzerCanDegradeToWriter() = runBlocking {
        val swarm = SwarmCoordinator(
            FakeRole("Researcher") { "evidence" },
            FakeRole("Analyzer") { throw IllegalArgumentException("Invalid JSON") },
            FakeRole("Writer") { assertEquals("", it.analysis); "draft" })
        assertEquals("draft", swarm.run("goal").draft)
    }
    @Test fun malformedWriterUsesExistingAnalysis() = runBlocking {
        val swarm = SwarmCoordinator(
            FakeRole("Researcher") { "evidence" },
            FakeRole("Analyzer") { "analysis" },
            FakeRole("Writer") { throw org.json.JSONException("Malformed") })
        assertEquals("analysis", swarm.run("goal").draft)
    }
    @Test fun emptyGoalIsRejected() = runBlocking {
        val unused = FakeRole("unused") { "x" }
        try { SwarmCoordinator(unused, unused, unused).run(" "); fail("Expected failure") }
        catch (_: IllegalArgumentException) {}
    }
    @Test fun invalidModelResponseIsRejected() = runBlocking {
        val transport = object : ChatTransport {
            override fun ask(key: String, turns: JSONArray) = """{"type":"tool","tool":"send_sms"}"""
        }
        try { ResearcherAgent(transport, "test").execute(SwarmContext("goal")); fail("Expected failure") }
        catch (_: IllegalArgumentException) {}
    }
    @Test fun modelRolesReceivePreviousStageEvidence() = runBlocking {
        val seen = mutableListOf<String>()
        val transport = object : ChatTransport {
            override fun ask(key: String, turns: JSONArray): String {
                val prompt = turns.getJSONObject(1).getString("content")
                seen.add(prompt)
                return """{"type":"final","answer":"result"}"""
            }
        }
        val result = SwarmCoordinator(ResearcherAgent(transport,"key"),AnalyzerAgent(transport,"key"),WriterAgent(transport,"key")).run("goal")
        assertEquals("result", result.draft)
        assertEquals(3, seen.size)
        assertTrue(seen[1].contains("Research notes"))
        assertTrue(seen[2].contains("Analysis"))
    }
}
