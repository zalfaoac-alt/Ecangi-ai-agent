package org.ecangi.agent.cleanv2

import org.ecangi.agent.cleanv2.components.ChatMessage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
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
        assertEquals("محادثة جديدة", speaking("ar") { ChatHistoryManager.titleFor(emptyList()) })
        assertEquals("مرحبا", ChatHistoryManager.titleFor(
            listOf(ChatMessage("assistant", "AI"), ChatMessage("user", "مرحبا"))
        ))
    }

    @Test fun rawReplyAndWarningSurviveStorage() {
        val message = ChatMessage("assistant", "Answer", rawReply = "Answer [1]", unverifiedLabel = "Not verified")
        val session = ChatSession("a", "t", listOf(message), 1L)
        assertEquals(message, ChatHistoryManager.deserialize(
            ChatHistoryManager.serialize(listOf(session))).single().messages.single())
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

    @Test fun explicitTrashAndRestoreSurviveEncryptedReloadAndStaleMessageSaves() {
        val file = java.io.File.createTempFile("eagle-trash", ".json")
        val previous = java.io.File(file.path + ".prev")
        val key = javax.crypto.KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val deviceKey = org.ecangi.agent.iaaa.deepmemory.DeviceKey
        val secure = org.ecangi.agent.iaaa.deepmemory.SecureJson
        try {
            deviceKey.override = { key }
            fun read() = ChatHistoryManager.deserialize(secure.text(file)!!)
            fun save(rows: List<ChatSession>): Boolean {
                secure.write(file, ChatHistoryManager.serialize(rows)); return true
            }
            val active = ChatSession("s", "Title", listOf(ChatMessage("user", "Original", 100)), 100)
            assertTrue(save(listOf(active)))
            val trashed = ChatHistoryManager.commitTrashDecision(active, true, ::read, ::save)!!
            assertTrue(trashed.trashed); assertEquals(1L, trashed.trashRevision)
            assertTrue(read().single().trashed)
            assertNull(ChatHistoryManager.startupSession(read()))
            val stale = active.copy(messages = active.messages + ChatMessage("assistant", "Later", 200),
                updatedAt = 200)
            save(ChatHistoryManager.merge(listOf(stale), read()))
            assertTrue(read().single().trashed); assertEquals("Later", read().single().messages.last().content)
            val restored = ChatHistoryManager.commitTrashDecision(trashed, false, ::read, ::save)!!
            assertFalse(restored.trashed); assertEquals(2L, restored.trashRevision)
            val oldTrashedScreen = trashed.copy(updatedAt = 300, messages = restored.messages)
            save(ChatHistoryManager.merge(listOf(oldTrashedScreen), read()))
            assertEquals(2L, read().single().trashRevision); assertFalse(read().single().trashed)
            assertEquals("s", ChatHistoryManager.startupSession(read())?.id)
            // same flag, obsolete UI decision
            assertNull(ChatHistoryManager.commitTrashDecision(active, true, ::read, ::save))
            assertTrue(org.ecangi.agent.iaaa.deepmemory.MemoryCrypto.isSealed(file.readBytes()))
        } finally {
            deviceKey.override = null
            file.delete(); previous.delete(); java.io.File(file.path + ".tmp").delete()
        }
    }

    @Test fun anUnwrittenOrUnreadableTrashDecisionDoesNotGetReportedAsSaved() {
        val active = ChatSession("s", "Title", emptyList(), 5)
        assertNull(ChatHistoryManager.commitTrashDecision(active, true, { listOf(active) }, { false }))
        // A writer that reports success but can't verify the new generation must not update the screen.
        assertNull(ChatHistoryManager.commitTrashDecision(active, true, { listOf(active) }, { true }))
        assertNull(ChatHistoryManager.commitTrashDecision(active, true, { emptyList() }, { error("must not write") }))
    }

    @org.junit.Test fun achievedLevelRoundTripsWithoutTreatingLegacyRepliesAsDeep() {
        val levels = listOf("deep", "fallback-model", "fast", null)
        val session = ChatSession("fixture", "test", levels.map { level ->
            org.ecangi.agent.cleanv2.components.ChatMessage("assistant", "reply", achievedLevel = level)
        }, updatedAt = 1L)
        val reloaded = ChatHistoryManager.deserialize(ChatHistoryManager.serialize(listOf(session))).single()
        org.junit.Assert.assertEquals(levels, reloaded.messages.map { it.achievedLevel })
    }

    @Test fun aRestartReturnsToTheSavedChatNotJustTheNewestOne() {
        val a = ChatSession("a", "A", listOf(ChatMessage("user", "q", 1L)), 9L)
        val b = ChatSession("b", "B", listOf(ChatMessage("user", "q", 1L)), 5L)
        assertEquals("b", ChatHistoryManager.resumeSession(listOf(a, b), "b")?.id)
        assertEquals("a", ChatHistoryManager.resumeSession(listOf(a, b), "never-saved")?.id)
        assertEquals("a", ChatHistoryManager.resumeSession(listOf(a, b.copy(trashed = true)), "b")?.id)
        assertNull(ChatHistoryManager.resumeSession(emptyList(), "x"))
        // A restored temporary chat never turns into a saved one, so its draft cannot reach the history.
        assertNull(ChatHistoryManager.resumeSession(listOf(a, b), "tmp", temporaryId = "tmp"))
    }
}
