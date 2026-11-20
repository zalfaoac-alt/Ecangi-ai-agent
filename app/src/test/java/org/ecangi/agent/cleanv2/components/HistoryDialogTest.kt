package org.ecangi.agent.cleanv2.components

import org.ecangi.agent.cleanv2.ChatSession
import org.junit.Assert.*
import org.junit.Test

class HistoryDialogTest {
    @Test fun subtitleReflectsMessageCount() {
        val session = ChatSession("id", "Example",
            listOf(ChatMessage("user", "Hello"), ChatMessage("assistant", "Hi")), 12L)
        assertEquals("2 رسالة", historySubtitle(session))
    }
}
