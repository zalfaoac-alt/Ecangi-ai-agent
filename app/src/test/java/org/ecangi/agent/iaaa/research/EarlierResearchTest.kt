package org.ecangi.agent.iaaa.research

import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.NativeTool
import org.ecangi.agent.iaaa.ToolDefinition
import org.ecangi.agent.iaaa.library.LibraryFixture
import org.ecangi.agent.iaaa.library.ResearchLibrary
import org.ecangi.agent.iaaa.library.ResearchLibraryTool
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class EarlierResearchTest {
    @get:Rule val temp = TemporaryFolder()
    private val question = "solar inverter cost in Beirut now"
    private fun library(personal: Boolean) = ResearchLibrary(temp.newFolder()).apply {
        keep(LibraryFixture.item("a", personal = personal), listOf(LibraryFixture.page()))
    }

    @Test fun whatWasFoundBeforeIsSaidWithItsPagesOnBothWays() = runBlocking {
        val library = library(false)
        listOf(EarlierResearch.of(library, question, null), EarlierResearch.of(ResearchLibraryTool({ library }),
            question)).forEach {
            assertTrue(it, "About 900 dollars." in it && "https://a.example/p" in it && it.startsWith("Researched "))
        }
        assertTrue(library.all().single().uses > 0)
    }

    @Test fun whatWasWrittenBesideHisOwnFactsNeverGoesIntoASearch() = runBlocking {
        val library = library(true)
        assertEquals("", EarlierResearch.of(library, question, null))
        assertEquals("", EarlierResearch.of(ResearchLibraryTool({ library }), question))
    }

    /**
     * More than three that bear on it: the others are at least named, with their pages, and nothing is cut in silence.
     */
    @Test fun theOthersThatBearOnItAreNamedToo() = runBlocking {
        val library = ResearchLibrary(temp.newFolder()).apply {
            (1..5).forEach { keep(LibraryFixture.item("r$it", at = it.toLong(), report = "x".repeat(5_000)),
                listOf(LibraryFixture.page())) }
        }
        listOf(EarlierResearch.of(library, question, null), EarlierResearch.of(ResearchLibraryTool({ library }),
            question)).forEach {
            assertEquals(5, Regex("Researched ").findAll(it).count())
            assertEquals(3, Regex("It said: ").findAll(it).count())
            assertEquals(5, Regex("It stood on: https://a.example/p").findAll(it).count())
            assertEquals(3, Regex("the rest is in the library").findAll(it).count())
        }
    }

    @Test fun withoutALibraryOrWithABrokenOneTheResearchSimplyBegins() = runBlocking {
        assertEquals("", EarlierResearch.of(null as NativeTool?, question))
        assertEquals("", EarlierResearch.of(object : NativeTool {
            override val definition = ToolDefinition("research_library", "", JSONObject())
            override suspend fun execute(arguments: JSONObject): String = error("broken")
        }, question))
    }

    /** Dot M5-18 to M5-20: what fits is told whole, and the three parts stand on their own lines. */
    @Test fun aReportThatFitsIsToldWholeAndALongerOneSaysSo() = runBlocking {
        suspend fun told(size: Int): List<String> {
            val library = ResearchLibrary(temp.newFolder()).apply {
                keep(LibraryFixture.item("a", report = "x".repeat(size - 1) + "Z"), listOf(LibraryFixture.page())) }
            return listOf(EarlierResearch.of(library, question, null),
                EarlierResearch.of(ResearchLibraryTool({ library }), question))
        }
        told(4_000).forEach { assertTrue(it, it.endsWith("?\nIt said: " + "x".repeat(3_999) +
            "Z\nIt stood on: https://a.example/p")) }
        told(4_001).forEach { assertTrue(it, "xx [… the rest is in the library]\n" in it) }
    }
}
