package org.ecangi.agent.iaaa

import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ToolContractsTest {
    @Test fun denyAllNeverApprovesAndReportsTheRefusalCode() = runBlocking {
        val call = NativeToolCall("1", "send_email", "{}")
        assertFalse(DenyAllAuthorizations().approved(call, JSONObject()))
        assertEquals("APPROVAL_REQUIRED_OR_DENIED", DenyAllAuthorizations().refusalCode(call, JSONObject()))
    }

    @Test fun anApprovingAuthorizationHasNoRefusalCode() = runBlocking {
        val allow = object : ToolAuthorization {
            override suspend fun approved(call: NativeToolCall, arguments: JSONObject) = true
        }
        assertNull(allow.refusalCode(NativeToolCall("1", "t", "{}"), JSONObject()))
    }

    @Test fun theModelTurnDefaultsAreEmptyAndTheResearchInstructionNamesTheTools() {
        assertTrue(ModelTurn("x").toolCalls.isEmpty())
        assertTrue(RESEARCH_WITHOUT_READING.contains("web_search") &&
            RESEARCH_WITHOUT_READING.contains("read_web_page"))
    }
}
