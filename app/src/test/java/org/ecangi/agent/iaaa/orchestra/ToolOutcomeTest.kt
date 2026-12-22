package org.ecangi.agent.iaaa.orchestra

import org.ecangi.agent.iaaa.NativeToolCall
import org.ecangi.agent.iaaa.ToolExecutionRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ToolOutcomeTest {
    private val app = NativeToolCall("1", "composio_execute", """{"tool_slug":"SHEETS_ADD","arguments":{}}""")
    private fun mcp(tool: String) = NativeToolCall("1", tool, """{"server":"s1","tool":"t","contract":"c"}""")
    private fun of(call: NativeToolCall, output: String, ok: Boolean = false) =
        ToolOutcome.of(call, ToolExecutionRecord("1", call.name, ok, output))!!
    private fun composio(code: String, type: String?) = of(app, """{"success":false,"error":{"code":"$code"}""" +
        (type?.let { ""","result_type":"$it"""" } ?: "") + "}")

    @Test fun onlyOutsideToolsAreJudged() {
        val alarm = NativeToolCall("1", "set_alarm", "{}")
        assertNull(ToolOutcome.of(alarm, ToolExecutionRecord("1", "set_alarm", true, "{}")))
        assertEquals("composio:SHEETS_ADD", of(app, "{}", true).key)
        assertEquals("mcp:s1/t", of(mcp("mcp_act"), "{}", true).key)
        assertEquals(true, of(app, "{}", true).good); assertFalse(of(app, "{}", true).mayReplace)
    }

    @Test fun aRefusalThatNeverLeftMayBeReplaced() {
        val r = composio("RATE_LIMIT", "blocked")
        assertEquals(false, r.good); assertTrue(r.mayReplace)
        val key = composio("AUTH", "blocked")
        assertNull("a missing key is not the tool's fault", key.good); assertTrue(key.mayReplace)
    }

    @Test fun anActionThatMayHaveHappenedIsNeverReplaced() {
        assertFalse(composio("NETWORK", "OUTCOME_UNKNOWN").mayReplace)
        assertFalse(composio("PROVIDER", "failed").mayReplace)
        assertFalse(composio("PROVIDER", null).mayReplace)
        val act = """{"success":false,"error_code":"TOOL_ERROR","native_status":"SERVER_REPORTED_ERROR"}"""
        assertFalse(of(mcp("mcp_act"), act).mayReplace)
        assertTrue("a proven read changes nothing", of(mcp("mcp_read"), act).mayReplace)
        assertTrue(of(mcp("mcp_act"), """{"error_code":"HTTP_503","native_status":"NOT_SENT_OR_REFUSED"}""").mayReplace)
    }

    @Test fun theOwnersDecisionIsNeverWorkedAround() {
        listOf("DENIED_OR_TIMED_OUT", "BUDGET_REACHED", "STOPPED", "STOPPED_OR_REPEAT", "OWNER_MUST_COMPLETE",
            "PERMISSION_DENIED", "INVALID_ARGUMENT").forEach {
            val r = composio(it, "blocked")
            assertNull(it, r.good); assertFalse(it, r.mayReplace)
        }
        listOf("RED_TOOL", "FINANCIAL_BLOCKED", "NEEDS_APPROVAL", "INVALID_ARGUMENTS", "STOPPED", "CANCELLED").forEach {
            val r = of(mcp("mcp_read"), """{"error_code":"$it","native_status":"NOT_SENT_OR_REFUSED"}""")
            assertNull(it, r.good); assertFalse(it, r.mayReplace)
        }
        val denied = of(app, "DENIED_BY_OWNER")
        assertNull(denied.good); assertFalse(denied.mayReplace)
    }
}
