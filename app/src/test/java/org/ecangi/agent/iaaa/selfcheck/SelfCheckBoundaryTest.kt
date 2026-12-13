package org.ecangi.agent.iaaa.selfcheck

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.ecangi.agent.iaaa.LLMProvider
import org.ecangi.agent.iaaa.ModelTurn
import org.ecangi.agent.iaaa.NativeTool
import org.ecangi.agent.iaaa.NativeToolCall
import org.ecangi.agent.iaaa.NativeToolOrchestrator
import org.ecangi.agent.iaaa.ToolDefinition
import org.ecangi.agent.iaaa.ToolPermission
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class SelfCheckBoundaryTest {
    @Test fun onlyKnownReadsWithTheirExactPermissionAreAvailableToTheSession() {
        val session = SelfCheckBoundary.Session()
        assertEquals(true, SelfCheckBoundary.allowed(session, "get_time", ToolPermission.READ_ONLY))
        assertEquals(true, SelfCheckBoundary.allowed(session, "gmail_open", ToolPermission.NATIVE_PAYLOAD_APPROVAL))
        assertFalse(SelfCheckBoundary.allowed(session, "get_time", ToolPermission.APPROVAL_REQUIRED))
        assertFalse(SelfCheckBoundary.allowed(session, "made_up_read", ToolPermission.READ_ONLY))
        assertFalse(SelfCheckBoundary.allowed(session, "read_document", ToolPermission.READ_ONLY))
        assertFalse(SelfCheckBoundary.allowed(session, "composio_execute", ToolPermission.NATIVE_PAYLOAD_APPROVAL))
        assertEquals(true, SelfCheckBoundary.allowed(kotlin.coroutines.EmptyCoroutineContext, "save_to_file", ToolPermission.READ_ONLY))
    }

    @Test fun evenAWriteIncorrectlyRegisteredAsReadOnlyCannotRunInSelfCheck() = runBlocking {
        var effects = 0
        val write = object : NativeTool {
            override val definition = ToolDefinition("save_to_file", "", JSONObject())
            override suspend fun execute(arguments: JSONObject): String {
                effects++
                return """{"success":true,"saved":true}"""
            }
        }
        var rounds = 0
        val provider = object : LLMProvider {
            override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn =
                if (++rounds == 1) ModelTurn(null, listOf(NativeToolCall("write-attempt", "save_to_file",
                    """{"name":"fixture.txt","content":"synthetic value"}"""))) else ModelTurn("Finished.")
        }
        val answer = withContext(SelfCheckBoundary.Session()) {
            NativeToolOrchestrator(provider, listOf(write), mapOf("save_to_file" to ToolPermission.READ_ONLY),
                allowModules = false).run("Self-check fixture")
        }
        assertEquals(0, effects)
        assertFalse(answer.toolResults.single().success)
        assertEquals("SELFCHECK_EFFECT_BLOCKED", answer.toolResults.single().output)
    }
}
