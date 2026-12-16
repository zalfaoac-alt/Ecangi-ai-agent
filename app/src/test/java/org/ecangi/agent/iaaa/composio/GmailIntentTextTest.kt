package org.ecangi.agent.iaaa.composio
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
class GmailIntentTextTest {
    @Test fun terminalSummaryKeepsOnlyTheProjectedLocalTimeAndDoesNotMutateEvidence() {
        val data = JSONObject("""{"message_id":"fixture_id","localTime":"Dec 1, 2026, 12:00 PM",
            "messageTimestamp":"2026-12-01T10:00:00Z","messages":[{"thread_id":"fixture_thread","reply_address":"fixture@example.test",
            "localTime":"Dec 2, 2026, 12:00 PM","messageTimestamp":"2026-12-02T10:00:00Z","body_unavailable":true}]}""")
        val clean = GmailIntentText.withoutIdentifiers(data)
        assertFalse(clean.has("message_id"))
        assertFalse(clean.has("messageTimestamp"))
        val row = clean.getJSONArray("messages").getJSONObject(0)
        assertFalse(row.has("thread_id"))
        assertFalse(row.has("reply_address"))
        assertFalse(row.has("messageTimestamp"))
        assertEquals("Dec 2, 2026, 12:00 PM", row.getString("localTime"))
        assertTrue(GmailIntentText.limited(clean))
        assertTrue(data.has("messageTimestamp"))
        assertTrue(data.getJSONArray("messages").getJSONObject(0).has("reply_address"))
    }
}
