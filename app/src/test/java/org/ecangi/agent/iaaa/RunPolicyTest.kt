package org.ecangi.agent.iaaa
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
class RunPolicyTest {
    @Test fun privateMaterialRequiresApprovalForNewExternalAddress() {
        val policy = RunPolicy("Read my note")
        policy.observe("read_saved_file", ToolExecutionRecord("id", "read_saved_file", true, "{}"))
        assertTrue(policy.urlNeedsApproval("read_web_page", JSONObject().put("url", "https://example.org/")))
    }
    @Test fun publicResearchKeepsExternalAddressesAvailable() {
        assertFalse(RunPolicy("Research").urlNeedsApproval("read_web_page", JSONObject().put("url", "https://example.org/")))
    }
}
