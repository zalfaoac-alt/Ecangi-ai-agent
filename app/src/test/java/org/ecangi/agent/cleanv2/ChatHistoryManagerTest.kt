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

    @Test fun verificationIsSavedWithTheMessageAndOldFilesStillLoad() {
        val s = ChatSession("a", "t", listOf(ChatMessage("assistant", "A", 1L, "{\"v\":1}"),
            ChatMessage("assistant", "B", 2L)), 3L)
        val restored = ChatHistoryManager.deserialize(ChatHistoryManager.serialize(listOf(s))).single().messages
        assertEquals("{\"v\":1}", restored[0].verification)
        assertNull(restored[1].verification)
        val old = ChatHistoryManager.deserialize(
            "[{\"id\":\"x\",\"title\":\"t\",\"messages\":[{\"role\":\"user\",\"content\":\"hi\",\"timestamp\":5}],\"updatedAt\":6}]")
        assertNull(old.single().messages.single().verification)
    }

    @Test fun aLongConversationKeepsEveryMessage() {
        val many = (1..120).map { ChatMessage(if (it % 2 == 0) "assistant" else "user", "m$it", it.toLong()) }
        val back = ChatHistoryManager.deserialize(ChatHistoryManager.serialize(listOf(ChatSession("a", "t", many, 1L))))
        assertEquals(120, back.single().messages.size)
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

    @Test fun rawReplyAndWarningSurviveStorage() {
        val message = ChatMessage("assistant", "Answer", rawReply = "Answer [1]", unverifiedLabel = "Not verified")
        val session = ChatSession("a", "t", listOf(message), 1L)
        assertEquals(message, ChatHistoryManager.deserialize(ChatHistoryManager.serialize(listOf(session))).single().messages.single())
    }

    @Test fun aStaleScreenCopyNeverDropsOrUndoesNewerSessions() {
        val voiceOld = ChatSession("v", "Voice", emptyList(), 1); val voiceNew = voiceOld.copy(updatedAt = 5)
        val mine = listOf(ChatSession("a", "A", emptyList(), 9), voiceOld)
        val merged = ChatHistoryManager.merge(mine, listOf(voiceNew, ChatSession("b", "B", emptyList(), 2)))
        assertEquals(listOf("a", "v", "b"), merged.map { it.id }); assertEquals(5L, merged[1].updatedAt)
    }

    @Test fun screenSnapshotsCannotChangeTheStoredTrashDecision() {
        val active = ChatSession("a", "Active", listOf(ChatMessage("user", "old", 1L)), 1)
        val archived = active.copy(trashed = true)
        val staleNewer = active.copy(messages = listOf(ChatMessage("user", "late", 8L)), updatedAt = 8)
        assertEquals(staleNewer.copy(trashed = true),
            ChatHistoryManager.merge(listOf(staleNewer), listOf(archived)).single())
        assertFalse(ChatHistoryManager.merge(listOf(archived.copy(updatedAt = 8)), listOf(active)).single().trashed)
    }
}
