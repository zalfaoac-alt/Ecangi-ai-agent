package org.ecangi.agent.iaaa.screen

import org.ecangi.agent.iaaa.ActionPolicy
import org.ecangi.agent.iaaa.ToolExecutionRecord
import org.junit.Assert.*
import org.junit.Test

class OverlayApprovalHandoffTest {
    private fun receipt(name: String, ok: Boolean, output: String) = ToolExecutionRecord("fixture", name, ok, output)

    @Test fun realDenialsProvideAFreshForegroundHandoffWithoutClaimingAllEffectsWereAborted() {
        val affected = listOf(
            receipt("forget", false, """{"status":"error","reason":"APPROVAL_REQUIRED_OR_DENIED"}"""),
            receipt("save_to_file", false, "APPROVAL_REQUIRED_OR_DENIED"),
            receipt("read_web_page", false, ActionPolicy.URL_NOT_ALLOWED))
        for (refusal in affected) {
            val message = OverlayApprovalHandoff.message(listOf(receipt("arithmetic", true, """{"result":3}"""), refusal))
            assertTrue(requireNotNull(message).contains("افتح تطبيق Eagle"))
            assertTrue(message.contains("هذا الإجراء وحده"))
            assertTrue(message.contains("لا تُعِد الخطوات"))
        }
    }

    @Test fun unrelatedFailuresAndSuccessfulResultsDoNotMasqueradeAsApprovalRequests() {
        assertNull(OverlayApprovalHandoff.message(listOf(
            receipt("forget", false, """{"status":"error","reason":"MEMORY_REVIEW_CHANGED"}"""),
            receipt("web_search", true, """{"results":[]}"""),
            receipt("compose_message", false, "APPROVAL_REQUIRED_OR_DENIED"))))
    }
}
