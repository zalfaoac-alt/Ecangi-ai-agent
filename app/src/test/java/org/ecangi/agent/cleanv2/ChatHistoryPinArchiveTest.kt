package org.ecangi.agent.cleanv2

import org.ecangi.agent.cleanv2.components.ChatMessage
import org.ecangi.agent.cleanv2.components.visibleSessions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatHistoryPinArchiveTest {
    private fun chat(
        id: String, at: Long, pinned: Boolean = false, archived: Boolean = false, trashed: Boolean = false
    ) =
        ChatSession(id, "chat $id", listOf(ChatMessage("user", "hello $id")), at, trashed, 0, pinned, archived)

    @Test fun pinAndArchiveSurviveSaveAndLoad() {
        val saved = ChatHistoryManager.serialize(listOf(chat("a", 2, pinned = true), chat("b", 1, archived = true)))
        val back = ChatHistoryManager.deserialize(saved).associateBy { it.id }
        assertTrue(back.getValue("a").pinned)
        assertFalse(back.getValue("a").archived)
        assertTrue(back.getValue("b").archived)
    }

    @Test fun oldFilesWithoutTheFlagsLoadAsOrdinaryChats() {
        val old = """[{"id":"x","title":"t","messages":[],"updatedAt":5}]"""
        val loaded = ChatHistoryManager.deserialize(old).single()
        assertFalse(loaded.pinned)
        assertFalse(loaded.archived)
    }

    @Test fun pinnedChatsComeFirstAndArchivedOnesLeaveTheMainList() {
        val all = listOf(chat("new", 9), chat("old", 1, pinned = true), chat("shelved", 5, archived = true))
        assertEquals(listOf("old", "new"), visibleSessions(all, "", trash = false).map { it.id })
        assertEquals(listOf("shelved"), visibleSessions(all, "", trash = false, archived = true).map { it.id })
    }

    /** CHT-05: a search looks everywhere but the trash; before, an archived chat was "not found" from the main list. */
    @Test fun aSearchFindsAnArchivedChatFromAnywhere() {
        val all = listOf(chat("a", 1, archived = true), chat("b", 2))
        assertEquals(listOf("a"), visibleSessions(all, "hello a", trash = false, archived = true).map { it.id })
        assertEquals(listOf("a"), visibleSessions(all, "hello a", trash = false).map { it.id })
        assertEquals(listOf("a", "b"), visibleSessions(all, "hello", trash = false).map { it.id }.sorted())
        assertEquals(listOf("b"), visibleSessions(all, "  ", trash = false).map { it.id })
    }

    @Test fun aTrashedChatShowsOnlyInTheTrashWhateverItsFlags() {
        val all = listOf(chat("a", 1, archived = true, trashed = true))
        assertEquals(listOf("a"), visibleSessions(all, "", trash = true).map { it.id })
        assertTrue(visibleSessions(all, "", trash = false, archived = true).isEmpty())
    }

    @Test fun theStartupChatSkipsArchivedAndTrashedChats() {
        val all = listOf(chat("arch", 9, archived = true), chat("bin", 8, trashed = true), chat("main", 1))
        assertEquals("main", ChatHistoryManager.startupSession(all)?.id)
    }

    @Test fun anOrdinarySaveKeepsThePinAndArchiveOfTheScreensCopy() {
        val onDisk = listOf(chat("a", 1))
        val mine = listOf(chat("a", 2, pinned = true))
        assertTrue(ChatHistoryManager.merge(mine, onDisk).single().pinned)
    }
}
