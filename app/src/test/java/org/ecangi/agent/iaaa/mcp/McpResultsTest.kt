package org.ecangi.agent.iaaa.mcp

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class McpResultsTest {
    private val a = JSONObject().put("server", "s1").put("tool", "write")

    @Test fun aRefusalNamesTheServerAndToolAndNeverClaimsAnEffect() {
        val j = JSONObject(McpResults.render(McpHub.Outcome(false, "STOPPED", ""), a))
        assertEquals("NOT_SENT_OR_REFUSED", j.getString("native_status")); assertFalse(j.getBoolean("success"))
        assertEquals("s1", j.getString("server")); assertEquals("write", j.getString("tool"))
    }

    @Test fun aRepliedCallIsSentAndEffectUnverifiedWithTheServerTextAsData() {
        val j = JSONObject(McpResults.render(McpHub.Outcome(true, "OK", "done"), a))
        assertEquals("SENT_REPLY_RECEIVED_EFFECT_UNVERIFIED", j.getString("native_status"))
        assertEquals("done", j.getString("untrusted_server_text"))
        assertFalse(j.getBoolean("effect_verified_by_eagle"))
    }

    @Test fun aToolErrorIsReportedAsTheServersErrorAndAnUnknownOutcomeAsUnknown() {
        assertEquals("SERVER_REPORTED_ERROR", McpResults.nativeStatus("TOOL_ERROR"))
        assertEquals("OUTCOME_UNKNOWN", McpResults.nativeStatus("OUTCOME_UNKNOWN_DO_NOT_REPEAT"))
        assertTrue(McpResults.denied("X", "NOT_SENT_OR_REFUSED").contains("native_status"))
    }

    @Test fun longNamesAreCutAndTextOverTheLimitIsReportedAsCut() {
        val long = JSONObject().put("server", "s".repeat(100)).put("tool", "t".repeat(100))
        val j = JSONObject(McpResults.render(McpHub.Outcome(true, "OK", "x".repeat(McpTextCut.LIMIT + 10)), long))
        assertEquals(40, j.getString("server").length); assertEquals(64, j.getString("tool").length)
        assertTrue(j.getBoolean("truncated")); assertEquals(McpTextCut.LIMIT + 10, j.getInt("full_length"))
    }
}
