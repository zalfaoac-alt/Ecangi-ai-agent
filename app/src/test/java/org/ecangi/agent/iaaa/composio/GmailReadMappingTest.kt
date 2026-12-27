package org.ecangi.agent.iaaa.composio

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.ecangi.agent.iaaa.NativeToolCall
import org.junit.Assert.assertNull
import org.junit.Test

class GmailReadMappingTest {
    @Test fun unknownKindsAndBrokenArgumentsAreRefused() {
        assertNull(GmailReadMapping.map(NativeToolCall("1", "gmail_read", "nope"), emptyList()))
        assertNull(GmailReadMapping.map(NativeToolCall("1", "gmail_read", "{\"kind\":\"delete\"}"), emptyList()))
    }

    @Test fun openNeedsAMessageTheOwnerWasShown() {
        val call = NativeToolCall("1", "gmail_read", "{\"kind\":\"open\",\"message_id\":\"abc123\"}")
        assertNull(GmailReadMapping.map(call, emptyList()))
    }

    @Test fun aModelCannotInjectAnOpaqueProviderPageTokenOrAnUnobservedThread() {
        val history = listOf("assistant" to (GmailIntentLookup.HISTORY +
            """{"gmail_listed_messages":[{"n":1,"thread_id":"known_thread"}]}"""))
        fun map(args: String) = GmailReadMapping.map(NativeToolCall("fixture", GmailIntentExecution.NAME, args),
            history)
        assertNull(map("""{"kind":"search","query":"fixture","page_token":"untrusted"}"""))
        assertNull(map("""{"kind":"awaiting","page_token":"untrusted"}"""))
        assertNull(map("""{"kind":"thread","thread_id":"unobserved_thread"}"""))
        val actual = requireNotNull(map("""{"kind":"thread","position":1}"""))
        assertEquals(GmailTools.THREAD, actual.name)
        assertEquals("known_thread", JSONObject(actual.arguments).getString("thread_id"))
    }
}
