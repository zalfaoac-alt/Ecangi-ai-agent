package org.ecangi.agent.cleanv2.components

import org.junit.Assert.assertEquals
import org.junit.Test

class ChatTopBarTest {
    @Test fun appBarNamesTheCorrectAgent() {
        assertEquals("Eagle", CHAT_TOP_BAR_TITLE)
    }
}
