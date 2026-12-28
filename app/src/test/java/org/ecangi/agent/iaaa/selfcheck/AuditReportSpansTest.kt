package org.ecangi.agent.iaaa.selfcheck

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class AuditReportSpansTest {
    @Test fun knownEvidenceIsRenderedAndAnUnrecognizedIdentityIsNeverEmitted() {
        val event = JSONObject().put("gen_ai.operation.name", "execute_tool")
            .put("gen_ai.tool.name", "synthetic-sensitive-content").put("error.type", "synthetic-private-error")
            .put("duration.ms", 10).put("dispatched", false).put("cost.usd.micros", 25)
        val row = JSONObject().put("spans", JSONArray().put(event))
        val text = buildString { renderAuditSpans(row) }
        assertEquals("  1. UNKNOWN_TOOL · UNKNOWN_ERROR · 10 ms · dispatched=false · cost=\$0.000025\n", text)
        assertFalse(text.contains("synthetic"))
    }
}
