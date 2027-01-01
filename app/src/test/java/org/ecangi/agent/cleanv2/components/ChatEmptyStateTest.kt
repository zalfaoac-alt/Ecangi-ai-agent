package org.ecangi.agent.cleanv2.components

import org.junit.Assert.assertEquals
import org.junit.Test

class ChatEmptyStateTest {
    @Test fun initialPromptIsDefined() {
        assertEquals("What can I help with?", EMPTY_STATE_PROMPT)
    }
}
