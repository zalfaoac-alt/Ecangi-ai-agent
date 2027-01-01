package org.ecangi.agent.iaaa.provider

import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.ArithmeticNativeTool
import org.ecangi.agent.iaaa.LLMProvider
import org.ecangi.agent.iaaa.ModelTurn
import org.ecangi.agent.iaaa.NativeTool
import org.ecangi.agent.iaaa.NativeToolCall
import org.ecangi.agent.iaaa.NativeToolOrchestrator
import org.ecangi.agent.iaaa.ProviderFailure
import org.ecangi.agent.iaaa.ToolDefinition
import org.ecangi.agent.iaaa.ToolPermission
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HandoffExecutionTest {
    private class Fixture(private val receipt: String, private val ignoreToolFence: Boolean = false) {
        var writes = 0
        var reads = 0
        var firstCalls = 0
        var replacementCalls = 0
        val offered = mutableListOf<List<String>>()
        val memory = object : NativeTool {
            override val definition = ToolDefinition("remember", "Write memory", JSONObject())
            override suspend fun execute(arguments: JSONObject): String {
                writes++
                return receipt
            }
        }
        private val arithmetic = object : NativeTool {
            private val actual = ArithmeticNativeTool()
            override val definition = actual.definition
            override suspend fun execute(arguments: JSONObject): String {
                reads++
                return actual.execute(arguments)
            }
        }
        private fun provider(block: suspend (JSONArray, JSONArray, String) -> ModelTurn) = object : LLMProvider {
            override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String) =
                block(messages, tools, toolChoice)
        }
        private val first = provider { _, _, _ ->
            firstCalls++
            if (firstCalls == 1) ModelTurn(null, listOf(NativeToolCall("memory-write", "remember",
                """{"key":"test","value":"fixture"}"""))) else throw ProviderNotDispatched()
        }
        private val replacement = provider { messages, tools, choice ->
            replacementCalls++
            offered += (0 until tools.length()).map { tools.getJSONObject(it).getJSONObject("function").getString(
                "name") }
            assertTrue(messages.toString().contains("memory-write"))
            if (tools.length() == 0) {
                assertEquals("none", choice)
                if (!ignoreToolFence) return@provider ModelTurn("The previous write could not be verified.")
            }
            if (replacementCalls == 1) ModelTurn(null, listOf(NativeToolCall("calculation", "arithmetic",
                """{"operation":"multiply","a":6,"b":7}"""))) else ModelTurn("42")
        }
        private val route = DynamicProviderRoute({ true }, { false }, {
            listOf(FreeFirstRoute.Candidate("first", { true }, first),
                FreeFirstRoute.Candidate("replacement", { true }, replacement))
        }, { "Unavailable" })
        val core = NativeToolOrchestrator(provider { messages, tools, choice ->
            checkNotNull(route.attempt(messages, tools, choice))
        }, listOf(memory, arithmetic), mapOf("remember" to ToolPermission.APPROVAL_REQUIRED,
            "arithmetic" to ToolPermission.READ_ONLY), allowModules = false)
    }

    @Test fun verifiedNativeWriteThenHandoffContinuesReadWithoutReplayingWrite() = runBlocking {
        val f = Fixture("""{"status":"saved","id":"stored"}""")
        val answer = f.core.run("Remember my test value, then calculate 6 times 7.")
        assertEquals(1, f.writes)
        assertEquals(1, f.reads)
        assertEquals(2, f.firstCalls)
        assertEquals(2, f.replacementCalls)
        assertEquals(listOf(listOf("arithmetic"), listOf("arithmetic")), f.offered)
        assertEquals(listOf("remember", "arithmetic"), answer.toolResults.map { it.name })
        assertEquals(42.0, JSONObject(answer.toolResults.last().output).getDouble("result"), 0.0)
    }

    @Test fun unverifiedNativeWriteCannotMintContinuationCapability() = runBlocking {
        val f = Fixture("""{"status":"saved"}""")
        val answer = f.core.run("Remember my test value, then calculate 6 times 7.")
        assertEquals(1, f.writes)
        assertEquals(0, f.reads)
        assertEquals(1, f.replacementCalls)
        assertEquals(listOf(emptyList<String>()), f.offered)
        assertEquals(listOf("remember"), answer.toolResults.map { it.name })
    }

    @Test fun replacementIgnoringFenceAfterUnverifiedWriteIsRejectedWithoutToolExecution() = runBlocking {
        val f = Fixture("""{"status":"saved"}""", ignoreToolFence = true)
        val error = runCatching { f.core.run("Remember my test value, then calculate 6 times 7.") }.exceptionOrNull()
        assertTrue(error is ProviderFailure.Unavailable)
        assertEquals("Provider handoff cannot repeat or add an external action.", error?.message)
        assertEquals(1, f.writes)
        assertEquals(0, f.reads)
        assertEquals(2, f.firstCalls)
        assertEquals(1, f.replacementCalls)
        assertEquals(listOf(emptyList<String>()), f.offered)
    }
}
