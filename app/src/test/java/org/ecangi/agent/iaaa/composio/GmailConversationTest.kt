package org.ecangi.agent.iaaa.composio

import org.ecangi.agent.iaaa.ToolExecutionRecord
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GmailConversationTest {
    @Test fun openedThreadHistoryRetainsOnlyObservedIdentityAndReplyMetadata() {
        val source = JSONObject("""{"id":"thread_fixture","messages":[{"messageId":"first_fixture","sender":"Alice <alice@example.test>","subject":"First","messageText":"fixture private body","payload":{"parts":[{"filename":"report.pdf","body":{"size":21,"attachmentId":"fixture_attachment"}}]}},{"messageId":"second_fixture","sender":"Bob <bob@example.test>","subject":"Second","messageText":"second body"}]}""")
        val data = GmailReadSummary.compactThread(source)
        assertEquals("thread_fixture", data.getString("thread_id"))
        val rows = data.getJSONArray("messages")
        assertEquals("First", rows.getJSONObject(0).getString("subject"))
        assertEquals("Second", rows.getJSONObject(1).getString("subject"))
        assertEquals("alice@example.test", rows.getJSONObject(0).getString("reply_address"))
        assertFalse(data.toString().contains("fixture_attachment"))
        val record = ToolExecutionRecord("read", GmailTools.THREAD, true,
            JSONObject().put("toolkit", "gmail").put("slug", GmailReadSummary.THREAD_SLUG)
                .put("success", true).put("read_only", true).put("result_type", "completed").put("data",
                    data).toString())
        val receipt = GmailReadSummary.openedReceipt(record)!!
        val history = GmailReadSummary.openedHistory(receipt)!!
        val ids = JSONObject(history).getJSONArray(GmailReadSummary.LISTED)
        assertEquals("first_fixture", ids.getJSONObject(0).getString("message_id"))
        assertEquals("thread_fixture", ids.getJSONObject(1).getString("thread_id"))
        assertEquals("bob@example.test", ids.getJSONObject(1).getString("reply_address"))
        assertFalse(history.contains("fixture private body"))
        assertFalse(history.contains("attachment"))
        assertNull(GmailReadSummary.openedReceipt(record.copy(success = false)))
        assertNull(GmailReadSummary.openedReceipt(record.copy(output = JSONObject(record.output).put("read_only",
            false).toString())))
    }

    @Test fun absentAndOversizeConversationEvidenceDoesNotBecomeACompleteRead() {
        assertTrue(GmailReadSummary.compactThread(JSONObject()).getBoolean("thread_data_unavailable"))
        val messages = org.json.JSONArray()
        repeat(5) { messages.put(JSONObject().put("messageId", "message_$it").put("messageText", "x".repeat(8_000))) }
        val thread = GmailReadSummary.compactThread(JSONObject().put("messages", messages))
        assertTrue(thread.getInt("omitted") > 0)
        assertTrue(thread.getJSONArray("messages").getJSONObject(0).getBoolean("body_truncated"))
    }

    @Test fun conversationProjectionPreservesReplyDirectionAndChronologyWithoutInventingMissingEvidence() {
        val thread = JSONObject("""{"id":"thread_fixture","messages":[
            {"messageId":"sent_fixture","labelIds":["SENT"],"messageTimestamp":"2026-12-01T10:00:00Z"},
            {"messageId":"reply_fixture","labelIds":["INBOX"],"messageTimestamp":"2026-12-02T10:00:00Z"},
            {"messageId":"unknown_fixture"}
        ]}""")
        val rows = GmailReadSummary.compactThread(thread).getJSONArray("messages")
        // The later incoming message is evidence to examine; a missing label is not proof of direction.
        assertTrue(rows.getJSONObject(0).getBoolean("sent"))
        assertFalse(rows.getJSONObject(1).getBoolean("sent"))
        assertEquals("2026-12-01T10:00:00Z", rows.getJSONObject(0).getString("messageTimestamp"))
        assertEquals("2026-12-02T10:00:00Z", rows.getJSONObject(1).getString("messageTimestamp"))
        assertTrue(rows.getJSONObject(2).isNull("sent"))
        assertTrue(rows.getJSONObject(2).isNull("messageTimestamp"))
    }

    @Test fun directionWithoutPositiveEvidenceRemainsUnknownAndUtcRemainsLocal() {
        val thread = JSONObject("""{"id":"thread_fixture","messages":[
            {"messageId":"self_fixture","labelIds":["INBOX","SENT"],"messageTimestamp":"2026-12-01T10:00:00Z"},
            {"messageId":"archive_fixture","labelIds":["IMPORTANT"]},
            {"messageId":"draft_fixture","labelIds":["DRAFT"]}
        ]}""")
        val compact = GmailReadSummary.compactThread(thread)
        val rows = compact.getJSONArray("messages")
        for (i in 0 until rows.length()) assertTrue(rows.getJSONObject(i).isNull("sent"))
        val sanitized = GmailIntentText.withoutIdentifiers(compact).getJSONArray("messages").getJSONObject(0)
        assertFalse(sanitized.has("messageTimestamp"))
        assertEquals(rows.getJSONObject(0).getString("localTime"), sanitized.getString("localTime"))
        assertFalse(sanitized.has("message_id"))
    }

    @Test fun listAndSingleMessageKeepOnlyPositiveDirectionEvidence() {
        val rows = org.json.JSONArray()
            .put(JSONObject().put("messageId", "inbox_fixture").put("labels", org.json.JSONArray().put("INBOX")))
            .put(JSONObject().put("messageId", "sent_fixture").put("labelIds", org.json.JSONArray().put("SENT")))
            .put(JSONObject().put("messageId", "draft_fixture").put("labelIds",
                org.json.JSONArray().put("DRAFT").put("SENT")))
            .put(JSONObject().put("messageId", "unknown_fixture").put("sent", true))
        val compact = GmailReadSummary.compactData(JSONObject().put("messages", rows)).getJSONArray("messages")
        assertFalse(compact.getJSONObject(0).getBoolean("sent"))
        assertTrue(compact.getJSONObject(1).getBoolean("sent"))
        assertTrue(compact.getJSONObject(2).isNull("sent"))
        assertTrue(compact.getJSONObject(3).isNull("sent"))
        assertFalse(GmailReadSummary.compactMessage(rows.getJSONObject(0)).getBoolean("sent"))
        assertTrue(GmailReadSummary.compactMessage(rows.getJSONObject(1)).getBoolean("sent"))
        assertTrue(GmailReadSummary.compactMessage(rows.getJSONObject(2)).isNull("sent"))
        assertTrue(GmailReadSummary.compactMessage(rows.getJSONObject(3)).isNull("sent"))
    }

    @Test fun promiseIdentityAndSourceTimeRemainRestrictedToOwnerStartedScan() {
        val raw = JSONObject("""{"id":"thread_fixture","messages":[{"messageId":"sent_fixture",
            "from":"Owner <owner@example.test>","to":"Other <other@example.test>","labelIds":["SENT"],
            "messageTimestamp":"2026-12-01T10:00:00Z","messageText":"I'll send the document."}]}""")
        val ordinary = GmailReadSummary.compactThread(raw).getJSONArray("messages").getJSONObject(0)
        val promise = GmailReadSummary.compactThread(raw, promiseRead = true).getJSONArray("messages").getJSONObject(0)
        assertFalse(ordinary.has("promise_identity"))
        assertFalse(ordinary.has("promise_message_time"))
        assertFalse(promise.has("sent"))
        assertFalse(promise.has("messageTimestamp"))
        assertEquals("2026-12-01T10:00:00Z", promise.getString("promise_message_time"))
        assertEquals("owner@example.test", promise.getJSONObject("promise_identity").getJSONObject("from").getString(
            "address"))
        assertEquals("other@example.test", promise.getJSONObject("promise_identity").getJSONObject("to").getString(
            "address"))
        assertEquals("I'll send the document.", promise.getString("untrusted_body"))
    }
}
