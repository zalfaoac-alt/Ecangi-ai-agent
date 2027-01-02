package org.ecangi.agent.iaaa.library

import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.AnswerSourceFlow
import org.ecangi.agent.iaaa.RunPolicy
import org.ecangi.agent.iaaa.execution.ExecutionPolicy
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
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
        assertEquals(mapOf(LibraryFixture.SOURCE to LibraryFixture.page().text), AnswerSourceFlow()
            .sessionSources(listOf(record)))
    }

    @Test fun aPublicResearchLetsTheNextSearchGoAndAPersonalOneAsks() {
        fun asks(personal: Boolean): Boolean {
            library.keep(LibraryFixture.item("a", report = "Clinic Hamra treats diabetes", personal = personal),
                emptyList())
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
        assertTrue("id a" in checkNotNull(ResearchLibraryTool.hint(listOf(ResearchLibrary.row(LibraryFixture.item("a"),
            1, 1)))))
    }

    /** D2-08: whatever its length, everything can be read to its last character. */
    @Test fun aLongResearchAndALongListAreReadToTheirEnd() {
        val report = (1..9000).joinToString(" ") { "r$it" }
        val page = (1..20000).joinToString(" ") { "p$it" }
        library.keep(LibraryFixture.item("a", report = report), (0..5).map { LibraryFixture.page(page, "s$it") })
        fun open(vararg args: Pair<String, Any>) = runBlocking {
            JSONObject(tool.execute(JSONObject(mapOf<String, Any>("id" to "a") + args))) }
        val first = open()
        var text = first.getString("report")
        var next = first.optInt("report_next_from")
        while (next > 0) open("from" to next).let { text += it.getString("report")
            next = it.optInt("report_next_from") }
        assertEquals(report, text)
        val later = first.getJSONArray("more_pages").getJSONObject(0).getString("sourceId")
        text = ""; next = 0
        do { val one = open("source" to later, "from" to next).getJSONArray("pages").getJSONObject(0)
            text += one.getString("text"); next = one.optInt("next_from") } while (next > 0)
        assertEquals(page, text)
        assertEquals("error", open("source" to "nowhere").getString("status"))
        repeat(13) { library.keep(LibraryFixture.item("b$it", at = it + 5L), emptyList()) }
        val seen = HashSet<String>()
        var skip = 0
        do { val rows = runBlocking { JSONObject(tool.execute(JSONObject().put("skip", skip))) }
            rows.getJSONArray("researches").let { all -> (0 until all.length()).forEach { seen += all.getJSONObject(it)
                .getString("id") } }
            skip = rows.optInt("next_skip") } while (skip > 0)
        assertEquals(14, seen.size)
    }
}
