package org.ecangi.agent.cleanv2

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** PRV-08: a search in a PDF reaches its last page, or says which pages it does not reach. */
class PageWordsTest {
    private fun words(count: Int, text: (Int) -> String?) = PageWords(count) { from, each ->
        (from until count).forEach { each(it, text(it)) } }

    /** Dot's witness: 301 pages, the word stands on the last one only. */
    @Test fun aSearchOverDisplayedPdfMustFindAdvertisedPage() = runBlocking {
        val words = words(301) { if (it == 300) "unique words" else "page $it" }
        words.readAll()
        assertEquals(listOf(300), FilePages.found((0 until 301).map(words::text), "unique"))
        assertNull(words.gap())
    }

    @Test fun beforeTheEndItSaysHowFarItHasCome() = speaking("en") {
        val said = ArrayList<String?>()
        lateinit var words: PageWords
        words = PageWords(50) { from, each -> (from until 50).forEach { each(it, "x");
            if (it == 44) said += words.gap() } }
        assertFalse(words.finished)
        runBlocking { words.readAll() }
        assertEquals(listOf<String?>("Searched so far: 40 of 50 pages"), said)
        assertTrue(words.finished)
    }

    @Test fun pagesThatCannotBeReadAndPagesWithoutWordsAreCounted() = speaking("en") {
        val words = words(5) { when (it) { 1 -> null; 2, 3 -> " "; else -> "text" } }
        runBlocking { words.readAll() }
        assertTrue(words.gap()!!, "read: 1 of 5" in words.gap()!! && "2 of 5" in words.gap()!!)
    }

    @Test fun aFileThatBreaksInTheMiddleNamesTheRestAsUnread() = speaking("en") {
        val words = PageWords(10) { _, each -> each(0, "first"); each(1, "second"); error("broken") }
        runBlocking { words.readAll() }
        assertEquals("second", words.text(1))
        assertTrue(words.gap()!!, "read: 8 of 10" in words.gap()!!)
    }

    @Test fun closingTheFileStopsAndOpeningItReadsOn() = runBlocking {
        var starts = emptyList<Int>()
        val words = PageWords(4) { from, each ->
            starts = starts + from
            (from until 4).forEach { if (it == 2 && starts.size == 1) throw CancellationException("closed");
                each(it, "p$it") }
        }
        try { words.readAll(); fail("not stopped") } catch (_: CancellationException) { assertFalse(words.finished) }
        words.readAll()
        assertEquals(listOf(0, 2), starts)
        assertEquals(listOf("p0", "p1", "p2", "p3"), (0 until 4).map(words::text))
        assertNull(words.gap())
    }
}
