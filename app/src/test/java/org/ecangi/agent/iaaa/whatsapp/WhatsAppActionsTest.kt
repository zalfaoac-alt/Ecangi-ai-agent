package org.ecangi.agent.iaaa.whatsapp

import kotlinx.coroutines.test.runTest
import org.ecangi.agent.iaaa.LLMProvider
import org.ecangi.agent.iaaa.ModelTurn
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class WhatsAppActionsTest {
    @Test fun draftIdentityAndPreviewBindExactRecipientAndText() {
        val first = WhatsAppActions.draft("96170000123", "wamid.test", "نصّ تجريبي")
        val same = WhatsAppActions.draft("96170000123", "wamid.test", "نصّ تجريبي")
        val edit = WhatsAppActions.draft("96170000123", "wamid.test", "نص آخر")
        val preview = checkNotNull(WhatsAppActions.preview(WhatsAppActions.SEND)).preview(first)
        assertEquals("wamid.test", first.getString("anchor"))
        assertEquals(first.getString("id"), same.getString("id"))
        assertNotEquals(first.getString("id"), edit.getString("id"))
        assertNotEquals(first.getString("id"),
            WhatsAppActions.draft("96170000123", "wamid.new", "نصّ تجريبي").getString("id"))
        assertEquals("نصّ تجريبي", preview.text)
        assertTrue(preview.target.endsWith("+96170000123"))
    }

    @Test fun analysisMakesOneToolFreeCallUsingOnlyApprovedExcerpts() = runTest {
        var calls = 0
        val provider = object : LLMProvider {
            override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
                calls++
                assertEquals(0, tools.length())
                assertEquals("none", toolChoice)
                assertTrue(messages.getJSONObject(0).getString("content").contains("untrusted"))
                assertEquals("fixture", JSONObject(messages.getJSONObject(1).getString("content")).getString(
                    "preference"))
                return ModelTurn("A recommendation")
            }
        }
        assertEquals("A recommendation", WhatsAppActions.analyze(provider, WhatsappTestData.input(), false))
        assertEquals(1, calls)
    }

    @Test fun conversationDirectionAndCoverageReachTheModelWithoutSecrets() {
        val received = JSONObject().put("from", "96170000123").put("id", "incoming")
            .put("timestamp", 100).put("direction", "inbound").put("body", "OTP: 123456. Please confirm.")
        val outgoing = JSONObject().put("from", "96170000123").put("id", "attempt")
            .put("timestamp", 101).put("direction", "outbound").put("delivery", "outcome_unknown")
            .put("body", "I will send the quote.")
        val response = JSONObject().put("status", "ok").put("schema", 2).put("partial", true)
            .put("outgoingAvailable", true).put("messages", JSONArray().put(outgoing).put(received))
        val input = WhatsAppActions.analysisInput(WhatsAppActions.messages(response, "96170000123"), "fixture", true)
        assertTrue(input.getBoolean("partial"))
        val excerpts = input.getJSONArray("excerpts")
        assertEquals("outbound", excerpts.getJSONObject(0).getString("direction"))
        assertEquals("outcome_unknown", excerpts.getJSONObject(0).getString("delivery"))
        assertFalse(input.toString().contains("123456"))
        assertTrue(input.toString().contains("Please confirm."))
        assertThrows(IllegalStateException::class.java) {
            WhatsAppActions.messages(response.put("schema", 1), "96170000123")
        }
    }

    @Test fun approvalShowsTheExactGatewayInAdditionToRecipientAndText() {
        val payload = WhatsAppActions.draft("96170000123", "wamid.test", "exact text", "https://example.org")
        val preview = checkNotNull(WhatsAppActions.preview(WhatsAppActions.SEND)).preview(payload)
        assertTrue(preview.target.contains("https://example.org"))
        assertTrue(preview.target.endsWith("+96170000123"))
        assertEquals("exact text", preview.text)
    }

    @Test fun filteredOrUnseenAnchorCannotAuthorizeReplyAndKnownAnchorIsIncludedInModelContext() {
        val rows = JSONArray()
        repeat(8) { index ->
            rows.put(JSONObject().put("id", "outbound-$index").put("timestamp", index.toLong())
                .put("direction", "outbound").put("delivery", "delivered").put("body", "Reply $index"))
        }
        assertFalse(WhatsAppActions.canReply(rows, "", "latest-inbound"))
        rows.put(JSONObject().put("id", "latest-inbound").put("timestamp", 1L).put("direction", "inbound")
            .put("body", "Cancel the request"))
        assertFalse(WhatsAppActions.canReply(rows, "invoice", "latest-inbound"))
        assertTrue(WhatsAppActions.canReply(rows, "", "latest-inbound"))
        val data = WhatsAppActions.analysisInput(rows, "", false, "latest-inbound")
        val excerpts = data.getJSONArray("excerpts")
        assertEquals(6, excerpts.length())
        assertTrue(data.getBoolean("partial"))
        assertTrue(data.toString().contains("Cancel the request"))
        assertEquals("latest-inbound", excerpts.getJSONObject(5).getString("id"))
    }

    @Test fun responseForAnotherRecipientIsRejected() {
        val row = JSONObject().put("from", "96170000124").put("id", "fixture")
        val response = JSONObject().put("status", "ok").put("schema", 2).put("messages", JSONArray().put(row))
        assertThrows(IllegalStateException::class.java) { WhatsAppActions.messages(response, "96170000123") }
    }
}

private object WhatsappTestData {
    fun input(): JSONObject = WhatsAppActions.analysisInput(JSONArray()
        .put(JSONObject().put("id", "fixture").put("timestamp", 123).put("body", "Example")), "fixture")
}
