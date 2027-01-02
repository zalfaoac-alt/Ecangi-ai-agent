package org.ecangi.agent.iaaa.deepmemory

import org.ecangi.agent.cleanv2.ChatHistoryManager
import org.ecangi.agent.cleanv2.ChatSession
import org.ecangi.agent.cleanv2.components.ChatMessage
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ConversationTrashTest {
    @Test fun rebuildAfterReloadDoesNotRecallTrashedMessagesUntilExplicitRestore() {
        val trash = ChatSession("archived", "Archived", listOf(
            ChatMessage("user", "quasar trail amber prism", 1),
            ChatMessage("assistant", "archived marker", 2)
        ), 3, trashed = true)
        val open = ChatSession("active", "Active", listOf(
            ChatMessage("user", "quasar trail cobalt prism", 4),
            ChatMessage("assistant", "active marker", 5)
        ), 6)
        val saved = ChatHistoryManager.deserialize(ChatHistoryManager.serialize(listOf(trash, open)))
        val query = "quasar trail amber cobalt prism"
        val recalled = DeepMemory.pastConversations(saved, query, emptyList()).joinToString()
        assertTrue(recalled.contains("active marker"))
        assertFalse(recalled.contains("archived marker"))
        val restored = saved.map { if (it.id == "archived") it.copy(trashed = false) else it }
        val after = ChatHistoryManager.deserialize(ChatHistoryManager.serialize(restored))
        assertTrue(DeepMemory.pastConversations(after, query, emptyList()).any { it.contains("archived marker") })
    }
}
