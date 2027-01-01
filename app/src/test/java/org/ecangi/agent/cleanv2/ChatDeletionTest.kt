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
        saved = listOf(chat("a"), chat("b"), chat("restored", trashed = false, revision = 2),
            chat("again", revision = 3), chat("live", false, 0))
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
        assertEquals(listOf("a"), ChatHistoryManager.merge(listOf(chat("a")), listOf(chat("a")), setOf("a")).map {
            it.id })
    }

    /** What must go with a chat is written down first, dropped after it, and stays known while it could not go. */
    @Test fun whatCouldNotGoIsKnownUntilItIsGone() {
        saved = listOf(chat("a"), chat("b"))
        val shown = saved
        var disk: String? = null
        val rests = ChatLeftovers({ disk }, { disk = it; true })
        var broken = true
        val settle = { rests.settle(saved.mapTo(HashSet()) { it.id }) { it.chat != "b" || !broken } }
        val delete = { ChatDeletion.commit(shown, { saved }, ::write) }
        assertNull("nothing goes when it cannot be written down",
            ChatDeletion.inOrder(shown, { false }, settle, delete))
        assertEquals(2, saved.size)
        assertEquals(2, ChatDeletion.inOrder(shown, rests::expect, settle, delete)!!.size)
        assertEquals("the failure is known", listOf("b"), rests.all().map { it.chat })
        assertTrue("no words are kept", !disk!!.contains("user"))
        broken = false
        ChatLeftovers({ disk }, { disk = it; true }).settle(emptySet()) { true }   // Eagle was closed and opened again
        assertEquals(0, rests.waiting())
    }

    @Test fun aFailedDeletionForgetsNothing() {
        saved = listOf(chat("a"))
        var disk: String? = null
        val rests = ChatLeftovers({ disk }, { disk = it; true })
        val dropped = ArrayList<String>()
        assertNull(ChatDeletion.inOrder(saved, rests::expect, { rests.settle(setOf("a")) { dropped.add(it.chat) } }) {
            null })
        assertTrue("its summary stays with it", dropped.isEmpty() && rests.waiting() == 0)
    }
}
