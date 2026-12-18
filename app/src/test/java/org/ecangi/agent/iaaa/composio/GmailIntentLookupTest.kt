package org.ecangi.agent.iaaa.composio

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GmailIntentLookupTest {
    @Test fun parseAndIdAcceptOnlyWellFormedValues() {
        assertNull(GmailIntentLookup.parse("not json"))
        assertEquals("abc123", GmailIntentLookup.id("abc123"))
        assertNull(GmailIntentLookup.id("a b"))
        assertNull(GmailIntentLookup.id(5))
    }

    @Test fun offeredFindsAToolByItsFunctionName() {
        val defs = JSONArray().put(JSONObject().put("function", JSONObject().put("name", "gmail_open")))
        assertTrue(GmailIntentLookup.offered(defs, "gmail_open"))
        assertFalse(GmailIntentLookup.offered(defs, "gmail_send"))
    }

    @Test fun nothingIsKnownWithoutAListingOrReceipt() {
        assertTrue(GmailIntentLookup.listed(emptyList()).isEmpty())
        assertFalse(GmailIntentLookup.known("message_id", "abc123", emptyList(), emptyList()))
        assertFalse(GmailIntentLookup.known("message_id", null, emptyList(), emptyList()))
    }
}
