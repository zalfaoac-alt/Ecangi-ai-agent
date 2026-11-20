package org.ecangi.agent.cleanv2.components

import org.junit.Assert.*
import org.junit.Test

class ChatTopBarTest {
    @Test fun appBarNamesTheCorrectAgent() {
        assertEquals("Ignacio AI agent", CHAT_TOP_BAR_TITLE)
    }
}
