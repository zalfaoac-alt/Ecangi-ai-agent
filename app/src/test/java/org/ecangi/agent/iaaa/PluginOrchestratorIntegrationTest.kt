package org.ecangi.agent.iaaa

import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class PluginOrchestratorIntegrationTest {
    private class Probe : BasePlugin {
        override val id = "sensitive_probe"
        override val access = PluginAccess.SENSITIVE_READ
        override val definition = ToolDefinition(
            id, "Consent-gated test probe",
            JSONObject("""{"type":"object","properties":{},"additionalProperties":false}""")
        )
        var calls = 0
        override suspend fun execute(arguments: JSONObject): String {
            calls++
            return """{"checked":true}"""
        }
    }

    private class ScriptedProvider : LLMProvider {
        var round = 0
        var advertised = false
        override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
            advertised = (0 until tools.length()).any {
                tools.getJSONObject(it).getJSONObject("function").getString("name") == "sensitive_probe"
            }
            return if (round++ == 0) ModelTurn(null,
                listOf(NativeToolCall("plugin_call_1", "sensitive_probe", "{}")))
            else ModelTurn("Done")
        }
    }

    @Test fun deniedPluginIsAdvertisedButNeverExecuted() = runBlocking {
        val plugin = Probe()
        val provider = ScriptedProvider()
        val registry = PluginRegistry(listOf(plugin),
            mapOf(plugin.id to PluginAccess.SENSITIVE_READ))
        val result = NativeToolOrchestrator(
            provider, emptyList(), emptyMap(), pluginRegistry = registry
        ).run("Check capability")
        assertTrue(provider.advertised)
        assertEquals(0, plugin.calls)
        assertFalse(result.toolResults.single().success)
        assertEquals("APPROVAL_REQUIRED_OR_DENIED", result.toolResults.single().output)
    }

    @Test fun explicitlyApprovedPluginExecutesThroughModelToolCall() = runBlocking {
        val plugin = Probe()
        val provider = ScriptedProvider()
        val gate = object : ToolAuthorization {
            override suspend fun approved(call: NativeToolCall, arguments: JSONObject) =
                call.id == "plugin_call_1"
        }
        val registry = PluginRegistry(listOf(plugin),
            mapOf(plugin.id to PluginAccess.SENSITIVE_READ), gate)
        val result = NativeToolOrchestrator(
            provider, emptyList(), emptyMap(), pluginRegistry = registry
        ).run("Check capability")
        assertEquals(1, plugin.calls)
        assertTrue(result.toolResults.single().success)
        assertEquals("Done", result.text)
    }
}
