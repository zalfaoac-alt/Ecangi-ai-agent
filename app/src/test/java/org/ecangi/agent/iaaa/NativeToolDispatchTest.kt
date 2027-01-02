package org.ecangi.agent.iaaa

import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertFalse
import org.junit.Test

class NativeToolDispatchTest {
    @Test fun forbiddenToolNeverRuns() = runBlocking {
        var executed = false
        val tool = object : NativeTool {
            override val definition = ToolDefinition("test_tool", "Test", JSONObject())
            override suspend fun execute(arguments: JSONObject): String {
                executed = true
                return "{}"
            }
        }
        val provider = object : LLMProvider {
            var calls = 0
            override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
                assertFalse(tools.toString().contains("test_tool"))
                return if (calls++ == 0) ModelTurn(null, listOf(NativeToolCall("id", "test_tool", "{}")))
                else ModelTurn("The operation was not run.")
            }
        }
        val result = NativeToolOrchestrator(provider, listOf(tool), mapOf("test_tool" to ToolPermission.FORBIDDEN),
            DenyAllAuthorizations(), allowModules = false).run("test")
        assertFalse(result.toolResults.single().success)
        assertFalse(executed)
    }
}
