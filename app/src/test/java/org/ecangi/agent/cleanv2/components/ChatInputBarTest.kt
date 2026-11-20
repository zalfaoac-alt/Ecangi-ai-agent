package org.ecangi.agent.cleanv2.components

import org.junit.Assert.*
import org.junit.Test

class ChatInputBarTest {
    @Test fun micIsOfferedOnlyWhenInputBlank() {
        assertTrue(showVoiceInput(""))
        assertTrue(showVoiceInput("   "))
        assertFalse(showVoiceInput("message"))
    }
}
