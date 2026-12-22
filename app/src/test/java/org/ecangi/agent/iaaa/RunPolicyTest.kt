package org.ecangi.agent.iaaa

import org.json.JSONObject
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RunPolicyTest {
    @Test fun aFreshRunHasSeenNoOutsideContentAndNoSearchApproval() {
        val policy = RunPolicy("What is the capital of France?")
        assertFalse(policy.outsideContentSeen())
        assertFalse(policy.searchApproved)
    }

    @Test fun anAddressNotInTheQuestionNeedsApprovalOnlyAfterPrivateDataIsInPlay() {
        val policy = RunPolicy("Summarise this page")
        val args = JSONObject().put("url", "https://example.com/a")
        assertFalse(policy.urlNeedsApproval("read_web_page", args))
        assertFalse(policy.urlNeedsApproval("web_search", args))
    }

    @Test fun privateMaterialRequiresApprovalForNewExternalAddress() {
        val policy = RunPolicy("Read my note")
        policy.observe("read_saved_file", ToolExecutionRecord("id", "read_saved_file", true, "{}"))
        assertTrue(policy.urlNeedsApproval("read_web_page", JSONObject().put("url", "https://example.org/")))
    }

    @Test fun publicResearchKeepsExternalAddressesAvailable() {
        assertFalse(RunPolicy("Research").urlNeedsApproval("read_web_page", JSONObject().put("url", "https://example.org/")))
    }
}
