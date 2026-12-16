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
}
