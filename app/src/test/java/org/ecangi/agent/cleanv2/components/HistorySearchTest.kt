package org.ecangi.agent.cleanv2.components

import org.ecangi.agent.cleanv2.speaking
import org.ecangi.agent.cleanv2.ChatSession
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HistorySearchTest {
    @Test fun aFoundChatShowsTheWordsAroundTheMatch() {
        val text = (1..12).joinToString(" ") { "كلمة$it" } + " موعد الطبيب الأحد " + (13..30).joinToString(" ") {
            "كلمة$it" }
        val chat = ChatSession("a", "صحة", listOf(ChatMessage("user", text)), 1, archived = true)
        val found = HistorySearch.snippet(chat, "الطبيب الاحد")!!
        assertTrue(found, found.startsWith("… ") && found.endsWith(" …") && found.contains("موعد الطبيب الأحد كلمة13"))
        assertNull("only the title matches", HistorySearch.snippet(chat, "صحة"))
        assertNull(HistorySearch.snippet(chat, " "))
        assertTrue(speaking("en") { historySubtitle(chat) }.endsWith("Archived"))
    }
}
