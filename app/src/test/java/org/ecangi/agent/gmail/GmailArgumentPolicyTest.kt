package org.ecangi.agent.gmail

import org.junit.Assert.*
import org.junit.Test

class GmailArgumentPolicyTest {
    @Test fun messageIdsAreBounded() {
        assertTrue(GmailArgumentPolicy.isMessageId("18f9a016b0010c5a"))
        assertFalse(GmailArgumentPolicy.isMessageId("../../etc/passwd"))
        assertFalse(GmailArgumentPolicy.isMessageId("https://gmail.googleapis.com"))
    }

    @Test fun labelIdsRejectQueriesAndControlData() {
        assertTrue(GmailArgumentPolicy.isLabelId("INBOX"))
        assertTrue(GmailArgumentPolicy.isLabelId("Label_987654321"))
        assertFalse(GmailArgumentPolicy.isLabelId("X/Y"))
        assertFalse(GmailArgumentPolicy.isLabelId("a?b"))
    }
}
