package org.ecangi.agent.cleanv2

import org.ecangi.agent.cleanv2.components.ChatMessage
import org.junit.Assert.*
import org.junit.Test

class ChatHistoryManagerTest {
    @Test fun sessionRoundTripPreservesIdsMessagesAndTimestamps() {
        val first = ChatSession("a", "المحادثة الأولى",
            listOf(ChatMessage("user", "مرحبا", 123L), ChatMessage("assistant", "أهلاً", 456L)), 500L)
        val second = ChatSession("b", "Second", listOf(ChatMessage("user", "Hello", 777L)), 900L)
        val restored = ChatHistoryManager.deserialize(
            ChatHistoryManager.serialize(listOf(first, second))
        )
        assertEquals(listOf("b", "a"), restored.map { it.id })
        assertEquals(123L, restored.last().messages.first().timestamp)
        assertEquals("أهلاً", restored.last().messages.last().content)
        assertEquals(500L, restored.last().updatedAt)
    }

    @Test fun upsertDoesNotDestroyUnrelatedConversations() {
        val a = ChatSession("a", "A", listOf(ChatMessage("user", "one", 1L)), 1L)
        val b = ChatSession("b", "B", listOf(ChatMessage("user", "two", 2L)), 2L)
        val revised = ChatSession("a", "A", listOf(ChatMessage("user", "changed", 3L)), 3L)
        val result = ChatHistoryManager.upsert(listOf(a, b), revised)
        assertEquals(2, result.size)
        assertEquals("a", result.first().id)
        assertEquals("changed", result.first().messages.single().content)
        assertEquals(b, result.last())
    }

    @Test fun titleUsesFirstUserMessageAndHandlesEmptyHistory() {
        assertEquals("محادثة جديدة", ChatHistoryManager.titleFor(emptyList()))
        assertEquals("مرحبا", ChatHistoryManager.titleFor(
            listOf(ChatMessage("assistant", "AI"), ChatMessage("user", "مرحبا"))
        ))
    }
}
