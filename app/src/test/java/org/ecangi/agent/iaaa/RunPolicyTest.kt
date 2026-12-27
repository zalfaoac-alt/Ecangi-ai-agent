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
        assertFalse(RunPolicy("Research").urlNeedsApproval("read_web_page",
            JSONObject().put("url", "https://example.org/")))
    }

    @Test fun insightAndOvernightResultsAreOwnerPrivateSoTheirWordsCannotLeaveInASearchUnasked() {
        listOf("creative_insight", "overnight_status").forEach { tool ->
            val policy = RunPolicy("Find me shipping options")
            val search = JSONObject().put("query", "zanzibar clove supplier shipping")
            assertFalse(tool, policy.searchNeedsApproval("web_search", search))
            policy.observe(tool, ToolExecutionRecord("id", tool, true,
                "{\"last_brief\":\"Zanzibar clove supplier quote\"}"))
            assertTrue(tool, policy.searchNeedsApproval("web_search", search))
            assertTrue(tool, tool in ActionPolicy.PRIVATE_TOOLS)
        }
    }

    @Test fun webDerivedInsightAndOvernightResultsCountAsOutsideContent() {
        val args = JSONObject().put("key", "car").put("value", "The owner's car is blue")
        listOf("creative_insight", "overnight_status").forEach { tool ->
            val policy = RunPolicy("Remember that my car is blue")
            assertFalse(tool, policy.outsideContentSeen())
            assertTrue(tool, policy.autoApproves("remember", args))
            policy.observe(tool, ToolExecutionRecord("id", tool, true, "{\"quote\":\"page text\"}"))
            assertTrue(tool, policy.outsideContentSeen())
            assertFalse(tool, policy.autoApproves("remember", args))
        }
        assertTrue("overnight_status" in ActionPolicy.UNTRUSTED_TOOLS)
        assertTrue("overnight_status" in org.ecangi.agent.iaaa.governance.ApprovalPolicy.OUTSIDE_CONTENT_TOOLS)
    }
}
