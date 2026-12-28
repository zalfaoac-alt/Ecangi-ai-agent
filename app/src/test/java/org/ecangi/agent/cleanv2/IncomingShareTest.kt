package org.ecangi.agent.cleanv2

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class IncomingShareTest {
    @Test fun sharedFilesAndTextAreTaken() {
        assertTrue(IncomingShare.accepts("android.intent.action.SEND", null, hasFile = true))
        assertTrue(IncomingShare.accepts("android.intent.action.SEND", "https://example.com", hasFile = false))
        assertTrue(IncomingShare.accepts("android.intent.action.SEND_MULTIPLE", null, hasFile = true))
    }

    @Test fun otherIntentsAndEmptySharesAreIgnored() {
        assertFalse(IncomingShare.accepts("android.intent.action.MAIN", "x", hasFile = false))
        assertFalse(IncomingShare.accepts("android.intent.action.SEND", " ", hasFile = false))
        assertFalse(IncomingShare.accepts(null, null, hasFile = false))
    }
}
