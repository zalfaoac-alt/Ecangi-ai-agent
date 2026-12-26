package org.ecangi.agent.cleanv2.components

import org.ecangi.agent.cleanv2.speaking
import org.ecangi.agent.cleanv2.ChatSession
import org.junit.Assert.*
import org.junit.Test

class HistoryDialogTest {
    @Test fun subtitleReflectsMessageCount() {
        val session = ChatSession("id", "Example",
            listOf(ChatMessage("user", "Hello"), ChatMessage("assistant", "Hi")), 12L)
        assertEquals("عدد الرسائل: 2", speaking("ar") { historySubtitle(session) })
    }

    @Test fun aFoundChatShowsTheWordsAroundTheMatch() {
        val text = (1..12).joinToString(" ") { "كلمة$it" } + " موعد الطبيب الأحد " + (13..30).joinToString(" ") { "كلمة$it" }
        val chat = ChatSession("a", "صحة", listOf(ChatMessage("user", text)), 1, archived = true)
        val found = HistorySearch.snippet(chat, "الطبيب الاحد")!!
        assertTrue(found, found.startsWith("… ") && found.endsWith(" …") && found.contains("موعد الطبيب الأحد كلمة13"))
        assertNull("only the title matches", HistorySearch.snippet(chat, "صحة"))
        assertNull(HistorySearch.snippet(chat, " "))
        assertTrue(speaking("en") { historySubtitle(chat) }.endsWith("Archived"))
    }

    @Test fun beforeAChatIsDeletedHeIsToldWhatGoesAndWhatStays() {
        val chat = ChatSession("a", "رحلة", listOf(ChatMessage("user", "x")), 1, trashed = true)
        val one = speaking("en") { deletionWarning(listOf(chat)) }
        assertTrue(one, one.contains("“رحلة”") && one.contains("cannot be undone") && one.contains("backup"))
        assertTrue(speaking("fr") { deletionWarning(listOf(chat, chat.copy(id = "b"))) }.contains("corbeille (2)"))
    }

    @Test fun searchFindsWordsInsideMessagesAndTrashIsSeparate() {
        val a = org.ecangi.agent.cleanv2.ChatSession("a", "سوق العمل", listOf(ChatMessage("user", "ماذا عن إكزا؟")), 2)
        val b = org.ecangi.agent.cleanv2.ChatSession("b", "طبخ", listOf(ChatMessage("user", "وصفة")), 1, trashed = true)
        assertEquals(listOf("a"), visibleSessions(listOf(a, b), "اكزا", trash = false).map { it.id })
        assertEquals(listOf("b"), visibleSessions(listOf(a, b), "", trash = true).map { it.id })
        assertEquals(emptyList<String>(), visibleSessions(listOf(a, b), "سيارة", trash = false).map { it.id })
    }
}
