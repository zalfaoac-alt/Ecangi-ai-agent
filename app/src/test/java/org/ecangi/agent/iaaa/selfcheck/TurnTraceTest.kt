package org.ecangi.agent.iaaa.selfcheck

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TurnTraceTest {
    @Test fun trustedSchemaKeysButNotValuesOrUnknownKeysEnterTheTrace() {
        val trace = TurnTrace("1.2.3", "abc123def456", 123L, selfCheck = true)
        trace.tool("gmail_open", setOf("message_id", "arbitrary_private_message"), setOf("message_id"),
            "STOPPED", 42L)
        trace.tool("private subject from provider", setOf("copied_private_content"), emptySet(),
            "unknown raw error detail", 1L)
        trace.model(0, 15L, null)
        trace.retry()
        trace.corrected()
        val json = trace.finish("chat", false, "ar-lb", null, 90L)
        val s = json.toString()
        for (unwanted in listOf("arbitrary_private_message", "private subject", "copied_private_content",
            "raw error detail"))
            assertFalse(s.contains(unwanted))
        val spans = json.getJSONArray("spans")
        val known = spans.getJSONObject(0)
        assertEquals("execute_tool", known.getString("gen_ai.operation.name"))
        assertEquals("gmail_open", known.getString("gen_ai.tool.name"))
        assertEquals("call-1", known.getString("gen_ai.tool.call.id"))
        assertEquals("STOPPED", known.getString("error.type"))
        assertEquals("message_id", known.getJSONArray("argument.keys").getString(0))
        assertEquals("UNKNOWN_TOOL", spans.getJSONObject(1).getString("gen_ai.tool.name"))
        assertEquals("UNKNOWN_ERROR", spans.getJSONObject(1).getString("error.type"))
        assertEquals("chat", spans.getJSONObject(2).getString("gen_ai.operation.name"))
        assertEquals(0, spans.getJSONObject(2).getInt("tools.exposed"))
        assertEquals("invoke_agent", json.getString("gen_ai.operation.name"))
        assertEquals("selfcheck", json.getString("purpose"))
        assertEquals(1, json.getInt("retry.count"))
        assertTrue(json.getBoolean("corrected"))
        assertTrue(json.getBoolean("incident"))
        assertFalse(json.getJSONObject("envelope").getBoolean("current"))
    }

    @Test fun anOrdinarySuccessfulTurnHasNoIncidentAndUntrustedFlagsAreNotSerialized() {
        val trace = TurnTrace("1.2.3", "abc123def456", 123L)
        val row = trace.finish("private mode", null, "private language", null, 3L)
        assertFalse(row.getBoolean("incident"))
        assertFalse(row.toString().contains("private"))
        assertEquals("normal", row.getString("purpose"))
    }

    @Test fun everyToolEagleHasIsNamedInTheReportAndNothingElseIs() {
        org.ecangi.agent.iaaa.governance.ActionGate.tools.forEach { assertEquals(it, TurnTrace.reportTool(it)) }
        assertEquals("UNKNOWN_TOOL", TurnTrace.reportTool("someone@example.com"))
    }
}
