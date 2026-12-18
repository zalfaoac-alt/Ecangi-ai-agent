package org.ecangi.agent.iaaa.composio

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
}
