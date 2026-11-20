package org.ecangi.agent.cleanv2.components

import org.junit.Assert.*
import org.junit.Test

class ChatMessageItemTest {
    @Test fun userMessageIsOutgoing() {
        val message = ChatMessage("user", "Hello", 1234L)
        assertTrue(isUserMessage(message))
        assertEquals(1234L, message.timestamp)
        assertEquals("Hello", message.content)
    }

    @Test fun assistantMessageIsNotOutgoing() {
        assertFalse(isUserMessage(ChatMessage("assistant", "Answer", 25L)))
    }
}
