package org.ecangi.agent.cleanv2

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.ecangi.agent.cleanv2.components.ChatMessage
import org.ecangi.agent.iaaa.deepmemory.ChatProject
import org.ecangi.agent.iaaa.phone.PhoneIntents
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FileScopeTest {
    private fun chat(id: String, project: String, sent: String, made: String) = ChatSession(id, id, listOf(
        ChatMessage("user", "x", 1L, attachment = sent), ChatMessage("assistant", "y", 2L, outputs = listOf(made))), 2L,
        project = project)
    private val chats = listOf(chat("a", "Home", "rent.pdf", "rent.docx"), chat("b", "Work", "plan.pdf", "plan.docx"),
        chat("c", "", "free.pdf", "free.docx"))

    /** ATT-25: two chats of two projects; neither reaches the other's file, attached or made. */
    @Test fun aProjectOpensOnlyItsOwnFiles() {
        listOf("rent.pdf", "rent.docx", "documents/rent.pdf").forEach {
            assertNull(it, FileScope.foreign(chats, it, "Home"))
            assertEquals("A different stored label cannot confer file permission", "Home",
                FileScope.foreign(chats, it, "home")) }
        listOf("plan.pdf", "plan.docx").forEach { assertEquals(it, "Work", FileScope.foreign(chats, it, "Home")) }
        assertEquals("", FileScope.foreign(chats, "free.pdf", "Home"))
        assertNull("a file two projects share", FileScope.foreign(chats + chat("d", "Work", "rent.pdf", "d.md"),
            "rent.pdf", "Work"))
    }

    /** Dot, 64a0d3c2: a chat outside projects does not reach into them by itself either. */
    @Test fun aChatOutsideProjectsOpensOnlyWhatIsOutside() {
        assertEquals("Work", FileScope.foreign(chats, "plan.pdf", ""))
        listOf("free.pdf", "free.docx", "imported.txt").forEach { assertNull(it, FileScope.foreign(chats, it, "")) }
        assertNull("work without a chat", FileScope.foreign(chats, "plan.pdf", null))
    }

    @Test fun sameLeafAcrossAuthoredFoldersDoesNotConferPermissionToAnotherProject() = runBlocking {
        val same = listOf(chat("p1", "Home", "a.txt", "created/report.pdf"),
            chat("p2", "Work", "b.txt", "agent_outputs/report.pdf"))
        assertNull(FileScope.foreign(same, "created/report.pdf", "Home"))
        assertEquals("Work", FileScope.foreign(same, "agent_outputs/report.pdf", "Home"))
        withContext(ChatProject("Home") + PhoneIntents.Owner("open report.pdf")) {
            assertFalse(FileScope.permits("agent_outputs/report.pdf") { same })
        }
        withContext(ChatProject("Home") + PhoneIntents.Owner("open wrongagent_outputs/report.pdf")) {
            assertFalse(FileScope.permits("agent_outputs/report.pdf") { same })
        }
        withContext(ChatProject("Home") + PhoneIntents.Owner("open agent_outputs/report.pdf")) {
            assertTrue(FileScope.permits("agent_outputs/report.pdf") { same })
        }
    }

    @Test fun onlyTheWholeFileNameCountsAsNamingIt() {
        listOf("اقرأ plan.pdf الآن", "Read PLAN.pdf.", "«plan.pdf»").forEach {
            assertTrue(it, FileScope.named(it, "documents/plan.pdf")) }
        listOf("make me a plan", "read plan", "read my-plan.pdf", "read plan.pdfx", "").forEach {
            assertFalse(it, FileScope.named(it, "plan.pdf")) }
    }

    @Test fun hisYesOpensItAndHisNoDoesNot() = runBlocking {
        for (allow in listOf(false, true)) {
            val ui = SessionToolApproval()
            val asked = async(start = CoroutineStart.UNDISPATCHED) {
                withContext(ChatProject("") + PhoneIntents.Owner("what is in the work plan?") +
                    OtherProjectConsent(ui)) {
                    FileScope.permits("plan.pdf") { chats } to (allow && FileScope.permits("plan.pdf") { chats })
                }
            }
            val card = requireNotNull(ui.pending.value)
            assertEquals("plan.pdf", card.target)
            assertTrue(card.preview, "Work" in card.preview)
            ui.decide(card.id, allow)
            assertEquals("a yes is asked once in a turn", allow to allow, asked.await())
        }
    }

    @Test fun withoutHisWordNothingOfAnotherPlaceOpens() = runBlocking {
        suspend fun opens(owner: String, more: kotlin.coroutines.CoroutineContext =
            kotlin.coroutines.EmptyCoroutineContext) =
            withContext(ChatProject("") + PhoneIntents.Owner(owner) + more) { FileScope.permits("plan.pdf") { chats } }
        assertFalse(opens("summarise my work"))
        assertTrue("he wrote its name", opens("summarise plan.pdf"))
        assertFalse("nobody is there to ask", opens("summarise plan.pdf", PhoneIntents.Unattended))
    }

    /** Dot, 63accf68: a sentence may end after the name; a longer name is another file. */
    @Test fun aLongerNameIsAnotherFile() {
        listOf("open plan.pdf.", "open plan.pdf, please", "plan.pdf?", "plan.pdf...", "plan.pdf - the old one",
            "(plan.pdf)")
            .forEach { assertTrue(it, FileScope.named(it, "plan.pdf")) }
        listOf("plan.pdf.bak", "plan.pdf-old", "plan.pdf_copy", "plan.pdf~", "plan.pdf..zip").forEach {
            assertFalse(it, FileScope.named("open $it", "plan.pdf")) }
        val known = listOf("plan.pdf", "my plan.pdf")
        assertFalse(FileScope.named("open my plan.pdf", "plan.pdf", known))
        assertTrue(FileScope.named("open my plan.pdf", "my plan.pdf", known))
        assertTrue(FileScope.named("open my plan.pdf and plan.pdf", "plan.pdf", known))
    }
}
