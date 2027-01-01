package org.ecangi.agent.cleanv2.components

import org.ecangi.agent.cleanv2.speaking
import org.ecangi.agent.cleanv2.ChatSession
import org.junit.Assert.assertEquals
import org.junit.Test

class HistoryDialogTest {
    @Test fun subtitleReflectsMessageCount() {
        val session = ChatSession("id", "Example",
            listOf(ChatMessage("user", "Hello"), ChatMessage("assistant", "Hi")), 12L)
        assertEquals("عدد الرسائل: 2", speaking("ar") { historySubtitle(session) })
    }

    @Test fun searchFindsWordsInsideMessagesAndTrashIsSeparate() {
        val a = org.ecangi.agent.cleanv2.ChatSession("a", "سوق العمل", listOf(ChatMessage("user", "ماذا عن إكزا؟")), 2)
        val b = org.ecangi.agent.cleanv2.ChatSession("b", "طبخ", listOf(ChatMessage("user", "وصفة")), 1, trashed = true)
        assertEquals(listOf("a"), visibleSessions(listOf(a, b), "اكزا", trash = false).map { it.id })
        assertEquals(listOf("b"), visibleSessions(listOf(a, b), "", trash = true).map { it.id })
        assertEquals(emptyList<String>(), visibleSessions(listOf(a, b), "سيارة", trash = false).map { it.id })
    }
}
