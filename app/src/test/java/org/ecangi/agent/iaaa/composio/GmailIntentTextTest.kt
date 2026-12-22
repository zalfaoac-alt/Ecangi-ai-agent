package org.ecangi.agent.iaaa.composio

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GmailIntentTextTest {
    @Test fun identifiersAreRemovedFromTheTopAndFromEveryRowWithoutChangingTheInput() {
        val input = JSONObject().put("thread_id", "t1")
            .put("messages", JSONArray().put(JSONObject().put("message_id", "m1").put("subject", "Hi")))
        val clean = GmailIntentText.withoutIdentifiers(input)
        assertFalse(clean.has("thread_id"))
        assertFalse(clean.getJSONArray("messages").getJSONObject(0).has("message_id"))
        assertEquals("Hi", clean.getJSONArray("messages").getJSONObject(0).getString("subject"))
        assertTrue(input.has("thread_id"))
    }

    @Test fun limitedIsTrueOnlyWhenSomethingWasCutOrOmitted() {
        assertFalse(GmailIntentText.limited(JSONObject()))
        assertTrue(GmailIntentText.limited(JSONObject().put("more", true)))
        assertTrue(GmailIntentText.limited(JSONObject().put("omitted", 2)))
        val row = JSONObject().put("body_truncated", true)
        assertTrue(GmailIntentText.limited(JSONObject().put("messages", JSONArray().put(row))))
    }

    @Test fun localAnswersFollowTheLanguageOfTheQuestion() {
        assertEquals("ar", GmailIntentText.local("مرحبا", "ar", "fr", "en"))
        assertEquals("en", GmailIntentText.local("hello there", "ar", "fr", "en"))
    }

    @Test fun errorCodeIsNullWithoutAReceipt() {
        assertEquals(null, GmailIntentText.errorCode(null))
    }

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
