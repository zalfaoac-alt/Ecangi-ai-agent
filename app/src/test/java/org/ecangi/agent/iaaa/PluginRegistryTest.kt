package org.ecangi.agent.iaaa

import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class PluginRegistryTest {
    private class SamplePlugin(override val access: PluginAccess) : BasePlugin {
        override val id = "sample_plugin"
        override val definition = ToolDefinition(id, "Test only", JSONObject())
        var executions = 0
        override suspend fun execute(arguments: JSONObject): String {
            executions++
            return "ok"
        }
    }

    @Test fun sensitivePluginFailsClosedWithoutAuthorization() = runBlocking {
        val plugin = SamplePlugin(PluginAccess.SENSITIVE_READ)
        val registry = PluginRegistry(listOf(plugin), mapOf(plugin.id to PluginAccess.SENSITIVE_READ))
        val result = registry.invoke(NativeToolCall("call1", plugin.id, "{}"))
        assertFalse(result.success)
        assertEquals("APPROVAL_REQUIRED_OR_DENIED", result.output)
        assertEquals(0, plugin.executions)
    }

    @Test fun explicitApprovalAllowsSensitivePlugin() = runBlocking {
        val plugin = SamplePlugin(PluginAccess.DEVICE_WRITE)
        val gate = object : ToolAuthorization {
            override suspend fun approved(call: NativeToolCall, arguments: JSONObject) = call.id == "approved"
        }
        val registry = PluginRegistry(listOf(plugin), mapOf(plugin.id to PluginAccess.DEVICE_WRITE), gate)
        assertTrue(registry.invoke(NativeToolCall("approved", plugin.id, "{}")).success)
        assertEquals(1, plugin.executions)
        assertFalse(registry.invoke(NativeToolCall("denied", plugin.id, "{}")).success)
        assertEquals(1, plugin.executions)
    }

    @Test fun pluginCannotSelfDowngradeHostPermission() {
        val plugin = SamplePlugin(PluginAccess.PUBLIC_READ)
        try {
            PluginRegistry(listOf(plugin), mapOf(plugin.id to PluginAccess.SENSITIVE_READ))
            fail("Expected host permission mismatch rejection")
        } catch (_: IllegalArgumentException) { }
    }

    @Test fun malformedArgumentsDoNotExecutePlugin() = runBlocking {
        val plugin = SamplePlugin(PluginAccess.PUBLIC_READ)
        val registry = PluginRegistry(listOf(plugin), mapOf(plugin.id to PluginAccess.PUBLIC_READ))
        assertFalse(registry.invoke(NativeToolCall("bad", plugin.id, "not-json")).success)
        assertEquals(0, plugin.executions)
    }
}
