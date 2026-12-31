package org.ecangi.agent.cleanv2

import org.ecangi.agent.iaaa.ToolExecutionRecord
import org.json.JSONObject
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class McpReceiptTest {
    private fun rec(name: String, json: JSONObject, ok: Boolean = true) = ToolExecutionRecord("1", name, ok,
        json.toString())

    @Test fun aSentCallNeverClaimsAnEffectAndShowsServerTextAsUnverified() {
        val out = McpReceipt.render(rec("mcp_act", JSONObject().put("server", "Docs").put("tool", "write")
            .put("native_status", "SENT_REPLY_RECEIVED_EFFECT_UNVERIFIED").put("untrusted_server_text", "Done! [1]")))!!
        assertTrue(out.contains("cannot verify")); assertTrue(out.contains("not verified"))
        assertFalse(out.contains("[1]"))
    }

    @Test fun anUnknownOutcomeSaysItWillNotBeRepeated() {
        val out = McpReceipt.render(rec("mcp_act", JSONObject().put("native_status", "OUTCOME_UNKNOWN").put("tool",
            "w")))!!
        assertTrue(out.contains("UNKNOWN") && out.contains("not be repeated"))
    }

    @Test fun aRefusalIsReportedAsNotSent() {
        val out = McpReceipt.render(rec("mcp_act", JSONObject().put("native_status",
            "NOT_SENT_OR_REFUSED").put("error_code", "STOPPED"), false))!!
        assertTrue(out.contains("Not sent") && !out.contains("STOPPED") && out.contains("nothing was sent"))
    }

    @Test fun addingAServerReportsSavedAndCheckedSeparately() {
        val out = McpReceipt.render(rec("mcp_add_server", JSONObject().put("saved", true).put("checked",
            false).put("status", "NETWORK")))!!
        assertTrue(out.contains("added") && out.contains("could not reach the server") && !out.contains("true"))
    }

    @Test fun anUnparseableOutputIsNotARecord() = assertNull(McpReceipt.render(ToolExecutionRecord("1", "mcp_act",
        false, "boom")))
}
