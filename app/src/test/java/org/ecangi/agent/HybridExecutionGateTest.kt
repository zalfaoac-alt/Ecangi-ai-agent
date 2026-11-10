package org.ecangi.agent

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class HybridExecutionGateTest {
    private class FakeTool(override val name: String, private val fail: Boolean = false) : LocalAgentTool {
        override val description = "test"
        var calls = 0
        override suspend fun run(input: String): String {
            calls++
            if (fail) error("simulated failure")
            return "verified"
        }
    }
    private fun decision(name: String, args: String = "{}") =
        AgentDecision.parse(JSONObject().put("type", "tool").put("tool", name).put("arguments", JSONObject(args)).toString())
    private suspend fun rejects(block: suspend () -> Unit) {
        try { block(); fail("Expected validation rejection") } catch (_: IllegalArgumentException) { }
    }

    @Test fun successfulClockRecorded() = kotlinx.coroutines.test.runTest {
        val tool = FakeTool("clock")
        val gate = HybridExecutionGate(AgentToolRegistry(listOf(tool)), "What time?")
        assertTrue(gate.execute(decision("clock")).success)
        assertEquals(1, tool.calls)
        assertEquals(listOf("verified"), gate.verified["clock"])
    }
    @Test fun unknownToolCannotExecute() = kotlinx.coroutines.test.runTest {
        val tool = FakeTool("clock")
        val gate = HybridExecutionGate(AgentToolRegistry(listOf(tool)), "hello")
        rejects { gate.execute(decision("shell")) }
        assertEquals(0, tool.calls)
        assertTrue(gate.verified.isEmpty())
    }
    @Test fun invalidArgumentsCannotExecute() = kotlinx.coroutines.test.runTest {
        val tool = FakeTool("clock")
        val gate = HybridExecutionGate(AgentToolRegistry(listOf(tool)), "hello")
        rejects { gate.execute(decision("clock", "{\"extra\":true}")) }
        assertEquals(0, tool.calls)
    }
    @Test fun missingOrMalformedArgumentsCannotExecute() = kotlinx.coroutines.test.runTest {
        val tool = FakeTool("clock")
        val gate = HybridExecutionGate(AgentToolRegistry(listOf(tool)), "hello")
        rejects { AgentDecision.parse(JSONObject().put("type","tool").put("tool","clock").toString()) }
        rejects { AgentDecision.parse(JSONObject().put("type","tool").put("tool","clock").put("arguments","oops").toString()) }
        assertEquals(0, tool.calls)
    }
    @Test fun repeatedActionRejected() = kotlinx.coroutines.test.runTest {
        val tool = FakeTool("clock")
        val gate = HybridExecutionGate(AgentToolRegistry(listOf(tool)), "hello")
        assertTrue(gate.execute(decision("clock")).success)
        rejects { gate.execute(decision("clock")) }
        assertEquals(1, tool.calls)
    }
    @Test fun failedToolIsNotVerified() = kotlinx.coroutines.test.runTest {
        val tool = FakeTool("clock", true)
        val gate = HybridExecutionGate(AgentToolRegistry(listOf(tool)), "hello")
        assertFalse(gate.execute(decision("clock")).success)
        assertTrue(gate.verified.isEmpty())
    }
    @Test fun unauthorizedNoteSaveRejected() = kotlinx.coroutines.test.runTest {
        val tool = FakeTool("notes")
        val gate = HybridExecutionGate(AgentToolRegistry(listOf(tool)), "hello")
        rejects { gate.execute(decision("notes_save", "{\"text\":\"secret\"}")) }
        assertEquals(0, tool.calls)
    }
    @Test fun corruptArithmeticRejected() = kotlinx.coroutines.test.runTest {
        val tool = FakeTool("arithmetic")
        val gate = HybridExecutionGate(AgentToolRegistry(listOf(tool)), "calculate")
        rejects { gate.execute(decision("arithmetic", "{\"operation\":\"divide\",\"a\":\"bad\",\"b\":2}")) }
        assertEquals(0, tool.calls)
    }
    @Test fun noteSaveRequiresReadAfterWrite() = kotlinx.coroutines.test.runTest {
        val notes = object : LocalAgentTool {
            override val name = "notes"
            override val description = "test notes"
            override suspend fun run(input: String): String {
                val args = JSONObject(input)
                return if (args.getString("action") == "save")
                    JSONObject().put("saved", true).put("id", "note-1").toString()
                else "[{\"id\":\"note-1\",\"text\":\"exact\"}]"
            }
        }
        val gate = HybridExecutionGate(AgentToolRegistry(listOf(notes)), "save this note")
        assertTrue(gate.execute(decision("notes_save", "{\"text\":\"exact\"}")).success)
        assertEquals(1, gate.verified["notes_save"]?.size)
    }
    @Test fun mismatchedNoteCannotBeVerified() = kotlinx.coroutines.test.runTest {
        val notes = object : LocalAgentTool {
            override val name = "notes"
            override val description = "test notes"
            override suspend fun run(input: String): String {
                return if (JSONObject(input).getString("action") == "save")
                    JSONObject().put("saved", true).put("id", "note-1").toString()
                else "[]"
            }
        }
        val gate = HybridExecutionGate(AgentToolRegistry(listOf(notes)), "save this note")
        assertFalse(gate.execute(decision("notes_save", "{\"text\":\"exact\"}")).success)
        assertTrue(gate.verified.isEmpty())
    }
    @Test fun invalidTaskLimitRejected() = kotlinx.coroutines.test.runTest {
        val tool = FakeTool("task_query")
        val gate = HybridExecutionGate(AgentToolRegistry(listOf(tool)), "tasks")
        rejects { gate.execute(decision("task_query", "{\"limit\":100}")) }
        rejects { gate.execute(decision("task_query", "{\"limit\":\"10\"}")) }
        assertEquals(0, tool.calls)
    }
    @Test fun finalClaimsRequireVerifiedExecution() = kotlinx.coroutines.test.runTest {
        assertFalse(ResponseToolConsistency.validate("I saved your note", emptyMap()))
        assertTrue(ResponseToolConsistency.validate("I saved your note", mapOf("notes_save" to listOf("verified"))))
        assertFalse(ResponseToolConsistency.validate("I emailed the report", mapOf("notes_save" to listOf("verified"))))
        assertTrue(ResponseToolConsistency.validate("Here is a general explanation.", emptyMap()))
    }
}
