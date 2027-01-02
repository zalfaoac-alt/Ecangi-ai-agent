package org.ecangi.agent.iaaa.research

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class JournalRepliesTest {
    @get:Rule val temporary = TemporaryFolder()
    private val job = "123e4567-e89b-12d3-a456-426614174000"
    private val file get() = File(temporary.root, "journal.json")
    private fun journal() = BackgroundResearchJournal(file, job, "v1") { true }
    private val page = "صفحة طويلة ".repeat(3_000)

    @Test fun aLongReplyIsReadBackAndAChangedOneIsRefused() {
        val replies = JournalReplies(file)
        assertTrue(replies.isEmpty())
        val name = replies.keep(page)
        assertEquals(page, replies.read(name))
        File(file.path + ".replies/$name").writeText("something else")
        assertNull(replies.read(name))
        assertNull(replies.read("0".repeat(64)))
        replies.erase()
        assertTrue(replies.isEmpty())
    }

    /** Hundreds of whole pages: the earlier history ended at 192 steps or 8 MB. */
    @Test fun aLongResearchIsNotStoppedByItsOwnHistory() = runBlocking {
        journal().initialize()
        val first = journal().cursor()
        repeat(230) { n -> first.perform("WEB", "page $n") { "$n $page" } }
        assertTrue(file.length() < 100_000)
        val again = journal().cursor()
        repeat(230) { n -> assertEquals("$n $page", again.perform("WEB", "page $n") { error("asked again") }) }
        again.assertExhausted()
    }

    @Test fun aLostReplyStopsTheReplayAndErasingTakesTheRepliesToo() = runBlocking {
        journal().initialize()
        journal().cursor().perform("WEB", "page") { page }
        File(file.path + ".replies").listFiles()!!.single().delete()
        val stopped = runCatching { journal().cursor().perform("WEB", "page") { error("asked again") } }
            .exceptionOrNull()
        assertEquals("RESEARCH_JOURNAL_UNREADABLE", (stopped as BackgroundResearchJournal.Blocked).code)
        BackgroundResearchJournal.erase(file)
        assertFalse(File(file.path + ".replies").exists())
        assertFalse(file.exists())
    }
}
