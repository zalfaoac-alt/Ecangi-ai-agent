package org.ecangi.agent.cleanv2.components

import org.ecangi.agent.cleanv2.ChatHistoryManager
import org.ecangi.agent.cleanv2.ChatSession
import org.junit.Assert.assertEquals
import org.junit.Test

class ChatProjectsTest {
    private fun chat(id: String, project: String, trashed: Boolean = false) =
        ChatSession(id, id, emptyList(), 1L, trashed = trashed, project = project)
    private val chats = listOf(chat("a", "بيت"), chat("b", ""), chat("c", "عمل"), chat("d", "بيت"),
        chat("e", "قديم", trashed = true))

    @Test fun chatsAreGroupedByTheProjectHeChose() {
        assertEquals(listOf("بيت", "عمل"), ChatProjects.names(chats))
        assertEquals(listOf("a", "d"), ChatProjects.of(chats, "بيت").map { it.id })
        assertEquals(chats, ChatProjects.of(chats, null))
        assertEquals("My house", ChatProjects.clean("  My \n  house "))
        assertEquals(" · 📁 بيت", historySubtitle(chats[0]).takeLast(9))
    }

    @Test fun theProjectIsSavedWithTheChatAndOldChatsHaveNone() {
        val saved = ChatHistoryManager.serialize(chats)
        fun List<ChatSession>.places() = map { it.id to it.project }.toSet()
        assertEquals(chats.places(), ChatHistoryManager.deserialize(saved).places())
        assertEquals("", ChatHistoryManager.deserialize("""[{"id":"x","title":"t","messages":[]}]""").single().project)
    }
}
