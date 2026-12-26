package org.ecangi.agent.cleanv2

import org.ecangi.agent.cleanv2.components.ChatMessage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** CHT-07: a chat goes for good only from the trash, and an older screen never writes it back. */
class ChatDeletionTest {
    private var saved = emptyList<ChatSession>()
    private fun write(all: List<ChatSession>): Boolean { saved = all; return true }
    private fun chat(id: String, trashed: Boolean = true, revision: Long = 1) =
        ChatSession(id, id, listOf(ChatMessage("user", id, 1)), 1, trashed, revision)

    @Test fun onlyChatsStillInTheTrashAsHeSawThemAreDeleted() {
        saved = listOf(chat("a"), chat("b"), chat("restored", trashed = false, revision = 2), chat("again", revision = 3), chat("live", false, 0))
        val shown = listOf(chat("a"), chat("restored"), chat("again"), chat("live"))
        assertEquals(listOf("a"), ChatDeletion.commit(shown, { saved }, ::write)!!.map { it.id })
        assertEquals(listOf("b", "restored", "again", "live"), saved.map { it.id })
    }

    @Test fun aFailedSaveIsNeverReportedAsDeleted() {
        saved = listOf(chat("a"))
        assertNull(ChatDeletion.commit(saved, { saved }) { false })
        assertNull("written but still there", ChatDeletion.commit(saved, { saved }) { true })
        assertTrue(ChatDeletion.commit(listOf(chat("z")), { saved }) { error("nothing to write") }!!.isEmpty())
    }

    @Test fun anOlderScreenDoesNotBringItBackButARestoredBackupDoes() {
        val stale = listOf(chat("a", trashed = false), chat("b", trashed = false))
        assertEquals(listOf("b"), ChatHistoryManager.merge(stale, listOf(chat("b")), setOf("a")).map { it.id })
        assertEquals(listOf("a"), ChatHistoryManager.merge(listOf(chat("a")), listOf(chat("a")), setOf("a")).map { it.id })
    }

    /** A summary or search row that cannot go keeps the chat in the trash; nothing is called deleted while a rest stays. */
    @Test fun whatWasMadeOutOfTheChatGoesFirstOrNothingGoes() {
        saved = listOf(chat("a"), chat("b"))
        val shown = saved
        val order = ArrayList<String>()
        val delete = { order += "delete"; ChatDeletion.commit(shown, { saved }, ::write) }
        assertNull(ChatDeletion.inOrder(shown, { order += it.id; it.id != "b" }, delete))
        assertEquals(listOf("a", "b") to listOf("a", "b"), order to saved.map { it.id })
        order.clear()
        assertEquals(2, ChatDeletion.inOrder(shown, { order += it.id; true }, delete)!!.size)
        assertEquals(listOf("a", "b", "delete", "a", "b"), order)
        assertTrue(saved.isEmpty())
    }
}
