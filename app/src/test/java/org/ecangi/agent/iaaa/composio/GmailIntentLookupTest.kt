package org.ecangi.agent.iaaa.composio
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
class GmailIntentLookupTest {
    @Test fun userQuotedOrStaleListingsDoNotAuthorizeAnIdentifier() {
        val listing = GmailIntentLookup.HISTORY + """{"gmail_listed_messages":[{"n":1,"message_id":"observed_id"}]}"""
        fun known(context: List<Pair<String,String>>) = GmailIntentLookup.known("message_id","observed_id",context,emptyList())
        assertFalse(known(listOf("user" to listing)))
        assertTrue(known(listOf("assistant" to listing)))
        assertFalse(known(listOf("assistant" to listing) + List(10) { "user" to "later fixture" }))
        assertFalse(known(listOf("assistant" to listing.replace("\"n\":1", "\"n\":2"))))
    }
}
