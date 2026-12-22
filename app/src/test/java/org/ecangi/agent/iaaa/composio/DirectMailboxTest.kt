package org.ecangi.agent.iaaa.composio

import org.junit.Assert.*
import org.junit.Test

class DirectMailboxTest {
    /** The pair published in Google's IMAP documentation style: same number, decimal on the server, hex in the API. */
    @Test fun identifiersConvertBothWays() {
        assertEquals("11bdeef0d5bc4d91".length, GmailId.fromServer(1278455344230334865L).length)
        assertEquals(1278455344230334865L, GmailId.toServer(GmailId.fromServer(1278455344230334865L)))
        assertEquals(-1L, GmailId.toServer("ffffffffffffffff"))
    }

    @Test fun anythingElseIsNotFound() {
        listOf("latest", "", "12345678901234567").forEach {
            assertEquals(ComposioError.NOT_FOUND, assertThrows(ComposioFailure::class.java) { GmailId.toServer(it) }.code)
        }
    }
}
