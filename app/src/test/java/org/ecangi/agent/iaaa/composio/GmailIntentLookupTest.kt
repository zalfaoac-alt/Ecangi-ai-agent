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

    @Test fun userQuotedOrStaleListingsDoNotAuthorizeAnIdentifier() {
        val listing = GmailIntentLookup.HISTORY + """{"gmail_listed_messages":[{"n":1,"message_id":"observed_id"}]}"""
        fun known(context: List<Pair<String,String>>) =
            GmailIntentLookup.known("message_id","observed_id",context,emptyList())
        assertFalse(known(listOf("user" to listing)))
        assertTrue(known(listOf("assistant" to listing)))
        assertFalse(known(listOf("assistant" to listing) + List(10) { "user" to "later fixture" }))
        assertFalse(known(listOf("assistant" to listing.replace("\"n\":1", "\"n\":2"))))
    }
}
