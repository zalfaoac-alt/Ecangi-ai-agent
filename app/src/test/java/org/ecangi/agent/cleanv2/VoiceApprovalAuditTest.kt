package org.ecangi.agent.cleanv2

import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.NativeToolCall
import org.ecangi.agent.iaaa.ToolAuthorization
import org.ecangi.agent.iaaa.ToolExecutionRecord
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class VoiceApprovalAuditTest {
    @Test fun missingOrDeniedProofIsDetectedWithoutTreatingAReadAsApprovalBypass() {
        assertTrue(VoiceApprovalAudit.missingProof(required = true, confirmed = false, refused = false))
        assertTrue(VoiceApprovalAudit.missingProof(required = false, confirmed = false, refused = true))
        assertFalse(VoiceApprovalAudit.missingProof(required = true, confirmed = true, refused = false))
        assertFalse(VoiceApprovalAudit.missingProof(required = false, confirmed = false, refused = false))
    }

    @Test fun evidenceFromAnotherCallCannotClearAnApprovalAnomaly() = runBlocking {
        var anomalies = 0
        val gate = object : ToolAuthorization {
            override suspend fun approved(call: NativeToolCall, arguments: JSONObject) = call.id == "approved"
        }
        val audit = VoiceApprovalAudit(gate, setOf("change")) { anomalies++ }
        assertTrue(audit.approved(NativeToolCall("approved", "change", "{}"), JSONObject()))
        assertFalse(audit.approved(NativeToolCall("denied", "change", "{}"), JSONObject()))
        assertFalse(audit.detect(listOf(ToolExecutionRecord("approved", "change", true, "{}"))))
        assertFalse(audit.detect(listOf(ToolExecutionRecord("denied", "change", false, "APPROVAL_REQUIRED_OR_DENIED"))))
        assertTrue(audit.detect(listOf(ToolExecutionRecord("unknown", "change", true, "{}"))))
        assertTrue(audit.detect(listOf(ToolExecutionRecord("denied", "change", true, "{}"))))
        assertEquals(2, anomalies)
    }
}
