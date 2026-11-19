package org.ecangi.agent.gmail

import org.junit.Assert.*
import org.junit.Test

class GmailSessionTest {
    @Test fun tokenNeverSurvivesDisconnect() {
        GmailSession.disconnect()
        assertFalse(GmailSession.connected())
        assertThrows(IllegalStateException::class.java) { GmailSession.bearer() }
    }

    @Test fun refusesBlankToken() {
        assertThrows(IllegalArgumentException::class.java) {
            GmailSession.connect("")
        }
        GmailSession.disconnect()
    }
}
