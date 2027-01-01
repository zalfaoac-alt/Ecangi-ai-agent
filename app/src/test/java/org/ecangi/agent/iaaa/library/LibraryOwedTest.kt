package org.ecangi.agent.iaaa.library

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LibraryOwedTest {
    @get:Rule val tmp = TemporaryFolder()
    private var saved = emptyMap<String, String>()
    private val told = mutableListOf<String>()
    private val names = object : LibraryOwed.Names {
        override fun read() = saved
        override fun save(all: Map<String, String>) { saved = all }
    }
    private val dir by lazy { File(tmp.root, "library") }
    private val library by lazy { ResearchLibrary(dir) }
    private fun owed() = LibraryOwed(names) { question, _ -> told += question }
    private fun one(id: String) = LibraryFixture.item(id, question = "q $id") to listOf(LibraryFixture.page())

    @Test fun aResearchThatCouldNotBeKeptIsToldOnceAndKeptAtTheNextChance() {
        val owed = owed()
        dir.writeText("no folder can be here")
        assertFalse(owed.keep(library, one("a")))
        assertFalse(owed.keep(library, one("a")))
        assertEquals(listOf("q a"), told)
        assertEquals(listOf("q a"), owed.retry(library).toList())
        dir.delete()
        assertTrue(owed.keep(library, one("b")))
        assertEquals(setOf("a", "b"), library.all().map { it.id }.toSet())
        assertTrue(owed.retry(library).isEmpty())
    }

    @Test fun afterAClosedAppHeIsStillToldWhatIsMissingUntilHeHasReadIt() {
        dir.writeText("no folder can be here")
        owed().keep(library, one("a"))
        val later = owed()
        assertEquals(listOf("q a"), later.retry(library).toList())
        later.seen()
        assertTrue(later.retry(library).isEmpty())
    }
}
