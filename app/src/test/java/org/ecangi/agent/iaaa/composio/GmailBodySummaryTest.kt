package org.ecangi.agent.iaaa.composio

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class GmailBodySummaryTest {
    @Test fun decodesOnlyTheRequestedMessageAndNeverIncludesMetadata() {
        val raw = JSONObject("""{"id":"a1","nextPageToken":"private","payload":{"parts":[{"mimeType":"text/plain","body":{"data":"aGVsbG8"}}]}}""")
        assertEquals("hello", GmailBodySummary.project(raw, "a1").getString("untrusted_body"))
        assertFalse(GmailBodySummary.project(raw, "a1").toString().contains("private"))
        assertEquals(0, GmailBodySummary.project(raw, "wrong").length())
    }

    @Test fun largeMessageIsMarkedAsPartial() {
        val raw = JSONObject().put("messageText", "a".repeat(20_000))
        val result = GmailBodySummary.project(raw, "a1")
        assertTrue(result.getBoolean("truncated"))
        assertEquals(12_000, result.getString("untrusted_body").length)
    }
    @Test fun htmlLinksAreTextAndScriptsAreNotIncluded() {
        val raw = JSONObject().put("messageHtml",
            """<a href="https://example.test">Offer</a><script>doNotRun()</script>""")
        val output = GmailBodySummary.project(raw, "a1").getString("untrusted_body")
        assertTrue(output.contains("Offer (https://example.test)"))
        assertFalse(output.contains("doNotRun"))
    }
}
