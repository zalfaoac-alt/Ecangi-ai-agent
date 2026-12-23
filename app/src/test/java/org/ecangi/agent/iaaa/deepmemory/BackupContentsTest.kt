package org.ecangi.agent.iaaa.deepmemory

import org.ecangi.agent.cleanv2.ChatSession
import org.ecangi.agent.cleanv2.components.ChatMessage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupContentsTest {
    private fun chat(id: String, at: Long, vararg said: Pair<Long, String>) =
        ChatSession(id, "chat $id", said.map { (time, text) -> ChatMessage("user", text, time) }, at)

    @Test fun joiningIsTheSameTwiceAndKeepsTheNewestTime() {
        val mine = listOf(chat("a", 2, 1L to "one", 2L to "two"))
        val other = listOf(chat("a", 3, 2L to "two", 3L to "three"), chat("b", 9, 9L to "nine"))
        val once = BackupContents.mergeSessions(mine, other)
        assertEquals(listOf("b", "a"), once.map { it.id })
        assertEquals(listOf("one", "two", "three"), once.last().messages.map { it.content })
        assertEquals(3L, once.last().updatedAt)
        assertEquals(once, BackupContents.mergeSessions(once, other))
    }

    @Test fun aCardNumberLeavesNeitherInTheCopyNorInTheReadableText() {
        val said = listOf(chat("a", 1, 1L to "4111 1111 1111 1111"))
        assertFalse(BackupContents.masked(said).single().messages.single().content.contains("4111"))
        val text = BackupContents.markdown(emptyList(), said)
        assertTrue(text.contains("### chat a"))
        assertFalse(text.contains("4111"))
    }
}
