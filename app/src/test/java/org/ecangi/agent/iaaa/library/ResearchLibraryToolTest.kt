package org.ecangi.agent.iaaa.library

import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.AnswerSourceFlow
import org.ecangi.agent.iaaa.RunPolicy
import org.ecangi.agent.iaaa.execution.ExecutionPolicy
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ResearchLibraryToolTest {
    @get:Rule val tmp = TemporaryFolder()
    private val library by lazy { ResearchLibrary(tmp.root) }
    private val tool by lazy { ResearchLibraryTool({ library }, { 3 * 86_400_000L + 1 }) }
    private fun run(vararg args: Pair<String, String>) =
        runBlocking { JSONObject(tool.execute(JSONObject(args.toMap()))) }

    @Test fun aSearchFindsAndAnIdOpensWithPagesAndDates() {
        library.keep(LibraryFixture.item("a"), listOf(LibraryFixture.page()))
        val found = run("query" to "inverter").getJSONArray("researches").getJSONObject(0)
        assertEquals("a", found.getString("id"))
        assertEquals(3, found.getInt("days_ago"))
        val open = run("id" to "a")
        assertEquals("About 900 dollars.", open.getString("report"))
        assertEquals(LibraryFixture.page().text, open.getJSONArray("pages").getJSONObject(0).getString("text"))
        assertEquals(1, library.all().single().uses)
        assertEquals("error", run("id" to "nothing").getString("status"))
        assertEquals("error", run("id" to "../index").getString("status"))
    }

    @Test fun anOpenedPageCanBeCitedLikeOneReadNow() {
        library.keep(LibraryFixture.item("a"), listOf(LibraryFixture.page()))
        val record = LibraryFixture.record("research_library", run("id" to "a"))
        assertEquals(mapOf(LibraryFixture.SOURCE to LibraryFixture.page().text), AnswerSourceFlow().sessionSources(listOf(record)))
    }

    @Test fun aPublicResearchLetsTheNextSearchGoAndAPersonalOneAsks() {
        fun asks(personal: Boolean): Boolean {
            library.keep(LibraryFixture.item("a", report = "Clinic Hamra treats diabetes", personal = personal), emptyList())
            val rules = RunPolicy("what changed since then?")
            rules.observe("research_library", LibraryFixture.record("research_library", run("id" to "a")))
            return rules.searchNeedsApproval("web_search", JSONObject().put("query", "Hamra diabetes"))
        }
        assertFalse(asks(false))
        assertTrue(asks(true))
    }

    @Test fun itOnlyReads() {
        assertEquals(ExecutionPolicy.Level.READ, ExecutionPolicy.levelOf(ResearchLibraryTool.NAME))
        assertNull(ResearchLibraryTool.hint(emptyList()))
        assertTrue("id a" in checkNotNull(ResearchLibraryTool.hint(listOf(ResearchLibrary.row(LibraryFixture.item("a"), 1, 1)))))
    }
}
