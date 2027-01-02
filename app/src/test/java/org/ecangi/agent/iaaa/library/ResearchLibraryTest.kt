package org.ecangi.agent.iaaa.library

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ResearchLibraryTest {
    @get:Rule val tmp = TemporaryFolder()
    private val library by lazy { ResearchLibrary(tmp.root) { 50 } }

    @Test fun whatWasKeptComesBackWordForWordAlsoInAnotherProcess() {
        val item = LibraryFixture.item("a", personal = true).copy(chat = "c", project = "p")
        assertTrue(library.keep(item, listOf(LibraryFixture.page())))
        val again = ResearchLibrary(tmp.root)
        assertEquals(item, again.item("a"))
        assertEquals(listOf(LibraryFixture.page()), again.pages("a"))
        assertEquals(listOf("a"), again.all().map { it.id })
        assertNull(again.item("b"))
    }

    @Test fun keepingTheSameResearchAgainRenewsItAndKeepsHowOftenItWasUsed() {
        library.keep(LibraryFixture.item("a"), listOf(LibraryFixture.page()))
        library.used("a"); library.part(setOf("a"), 3)
        library.keep(LibraryFixture.item("a", at = 9, report = "Now 800."), emptyList())
        val row = library.all().single()
        assertEquals(listOf(9L, 50L, 1L, 3L, 0L), listOf(row.at, row.usedAt, row.uses.toLong(), row.part.toLong(),
            row.pageChars.toLong()))
        assertEquals(emptyList<LibraryPage>(), library.pages("a"))
    }

    @Test fun theBestMatchComesFirstAndNothingOfAnotherProject() {
        library.keep(LibraryFixture.item("a"), emptyList())
        library.keep(LibraryFixture.item("b", question = "Olive oil prices", report = "Up this year.")
            .copy(project = "farm"), emptyList())
        assertEquals("b", library.find("olive oil", 5).first().id)
        assertEquals(emptyList<LibraryRow>(), library.find("olive oil", 5, project = "").filter { it.id == "b" })
    }

    @Test fun onlyWhatLiesInTheTrashCanBeErased() {
        library.keep(LibraryFixture.item("a"), listOf(LibraryFixture.page()))
        assertEquals(0, library.erase(setOf("a")))
        library.keep(LibraryFixture.item("a"), listOf(LibraryFixture.page("newer")))
        library.trash(setOf("a"))
        assertTrue(library.all().isEmpty())
        library.restore(setOf("a"))
        assertEquals(1, library.all().size)
        library.trash(setOf("a"))
        assertEquals(1, library.erase(setOf("a")))
        assertTrue(library.empty())
        assertEquals(setOf("index.json", "index.json.prev"), tmp.root.list().orEmpty().toSet())
        assertTrue("nothing of it is left", tmp.root.listFiles().orEmpty().none { "inverter" in it.readText() })
        assertNull(library.item("a"))
    }

    @Test fun droppingPageTextsKeepsTheReportAndItsQuotes() {
        repeat(2) { library.keep(LibraryFixture.item("a"), listOf(LibraryFixture.page())) }
        library.dropPages(setOf("a"))
        assertEquals(LibraryFixture.item("a"), library.item("a"))
        assertTrue(library.pages("a").isEmpty())
        assertEquals(0, library.all().single().pageChars)
    }

    @Test fun aDeletedChatTakesItsResearchesAndNoOther() {
        library.keep(LibraryFixture.item("a").copy(chat = "c1"), emptyList())
        library.keep(LibraryFixture.item("task"), emptyList())
        library.keep(LibraryFixture.item("b").copy(chat = "c2"), emptyList())
        library.keep(LibraryFixture.item("none"), emptyList())
        library.forget("c1", setOf("task"))
        library.forget("", emptySet())
        assertEquals(setOf("b", "none"), library.all().map { it.id }.toSet())
    }

    @Test fun aLostOrBrokenIndexIsBuiltAgainFromTheResearches() {
        library.keep(LibraryFixture.item("a"), listOf(LibraryFixture.page()))
        File(tmp.root, "index.json").delete()
        assertEquals(listOf("a"), library.all().map { it.id })
        File(tmp.root, "index.json").writeText("[{")
        assertEquals(listOf("a"), library.all().map { it.id })
    }

    @Test fun anIdNeverLeadsOutOfTheLibrary() {
        assertThrows(IllegalArgumentException::class.java) { library.item("../x") }
    }

    /** GPT, phase 3: cut off at any of the files, the library holds one whole version: the earlier or the new one. */
    @Test fun aWriteThatWasCutOffLeavesOneWholeVersion() {
        val old = LibraryFixture.item("a") to listOf(LibraryFixture.page())
        val new = LibraryFixture.item("a", at = 9, report = "Now 800.") to listOf(LibraryFixture.page("newer"))
        library.keep(old.first, old.second)
        val files = listOf("write.ahead.json" to LibraryCodec.pair(new.first, new.second),
            "a.json" to LibraryCodec.item(new.first),
            "a.pages.json" to LibraryCodec.pages(new.second))
        for (done in 1..files.size) {
            val dir = tmp.newFolder()
            ResearchLibrary(dir).keep(old.first, old.second)
            files.take(done).forEach { (name, text) -> File(dir, name).writeText(text) }
            val again = ResearchLibrary(dir)
            assertEquals("after file $done", new, again.whole("a"))
            assertEquals(9L, again.all().single().at)
            assertFalse(File(dir, "write.ahead.json").exists())
        }
        val dir = tmp.newFolder()
        ResearchLibrary(dir).keep(old.first, old.second)
        File(dir, "write.ahead.json").writeText("{\"item\":")
        assertEquals("a note that never became whole changes nothing", old, ResearchLibrary(dir).whole("a"))
    }

    @Test fun aNoteThatCannotBePutAwayIsReadFromTheNoteAndGoesWithItsChat() {
        val dir = tmp.newFolder()
        val new = LibraryFixture.item("a").copy(chat = "c") to listOf(LibraryFixture.page())
        File(dir, "write.ahead.json").writeText(LibraryCodec.pair(new.first, new.second))
        File(dir, "a.json/x").mkdirs()   // nothing can be written at that place
        assertEquals(new, ResearchLibrary(dir).whole("a"))
        ResearchLibrary(dir).forget("c", emptySet())
        assertFalse(File(dir, "write.ahead.json").exists())
    }

    /** Dot M7-30. */
    @Test fun theNewestStandsFirst() {
        listOf("a" to 5L, "b" to 9L, "c" to 1L).forEach { (id, at) -> library.keep(LibraryFixture.item(id, at = at),
            emptyList()) }
        assertEquals(listOf("b", "a", "c"), library.all().map { it.id })
    }

    /** Dot M7-29: the list keeps the first 1500 letters, the item all of them. */
    @Test fun theListKeepsTheBeginningAndTheItemEverything() {
        val long = "x".repeat(1_499) + "YZ"
        library.keep(LibraryFixture.item("a", report = long), emptyList())
        assertEquals("x".repeat(1_499) + "Y", library.all().single().words)
        assertEquals(long, library.item("a")!!.report)
    }
}
