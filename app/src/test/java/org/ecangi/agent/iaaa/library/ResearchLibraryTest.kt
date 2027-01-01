package org.ecangi.agent.iaaa.library

import java.io.File
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ResearchLibraryTest {
    @get:Rule val tmp = TemporaryFolder()
    private val library by lazy { ResearchLibrary(tmp.root) { 50 } }

    @Test fun whatWasKeptComesBackWordForWordAlsoInAnotherProcess() {
        val item = LibraryFixture.item("a", chat = "c", project = "p", personal = true)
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
        assertEquals(listOf(9L, 50L, 1L, 3L, 0L), listOf(row.at, row.usedAt, row.uses.toLong(), row.part.toLong(), row.pageChars.toLong()))
        assertEquals(emptyList<LibraryPage>(), library.pages("a"))
    }

    @Test fun theBestMatchComesFirstAndNothingOfAnotherProject() {
        library.keep(LibraryFixture.item("a"), emptyList())
        library.keep(LibraryFixture.item("b", question = "Olive oil prices", report = "Up this year.", project = "farm"), emptyList())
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
        library.keep(LibraryFixture.item("a", chat = "c1"), emptyList())
        library.keep(LibraryFixture.item("task"), emptyList())
        library.keep(LibraryFixture.item("b", chat = "c2"), emptyList())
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
}
