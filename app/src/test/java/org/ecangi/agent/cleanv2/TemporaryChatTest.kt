package org.ecangi.agent.cleanv2

import org.junit.Assert.*
import org.junit.Test

class TemporaryChatTest {
    @Test fun aTemporaryChatIsNeverSaved() {
        assertFalse(TemporaryChat.saved("t", "t"))
        assertTrue(TemporaryChat.saved("a", "t"))
        assertTrue(TemporaryChat.saved("a", null))
    }
}
