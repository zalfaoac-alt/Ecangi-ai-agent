package org.ecangi.agent.cleanv2

import org.ecangi.agent.cleanv2.components.ChatMessage
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FileScopeTest {
    private fun chat(id: String, project: String, sent: String, made: String) = ChatSession(id, id, listOf(
        ChatMessage("user", "x", 1L, attachment = sent), ChatMessage("assistant", "y", 2L, outputs = listOf(made))), 2L, project = project)
    private val chats = listOf(chat("a", "Home", "rent.pdf", "rent.docx"), chat("b", "Work", "plan.pdf", "plan.docx"),
        chat("c", "", "free.pdf", "free.docx"))

    /** ATT-25: two chats of two projects; neither reaches the other's file, attached or made. */
    @Test fun aProjectOpensOnlyItsOwnFiles() {
        listOf("rent.pdf", "rent.docx", "documents/rent.pdf").forEach { assertTrue(it, FileScope.permits(chats, it, " home ")) }
        listOf("plan.pdf", "plan.docx", "free.pdf").forEach { assertFalse(it, FileScope.permits(chats, it, "Home")) }
        assertFalse(FileScope.permits(chats, "rent.pdf", "Work"))
        assertTrue("a file two projects share", FileScope.permits(chats + chat("d", "Work", "rent.pdf", "d.md"), "rent.pdf", "Work"))
    }

    @Test fun aChatOutsideProjectsAndAFileOfNoChatStayOpen() {
        listOf(null, "").forEach { assertTrue(FileScope.permits(chats, "plan.pdf", it)) }
        assertTrue(FileScope.permits(chats, "imported.txt", "Home"))
    }
}
