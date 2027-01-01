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
        listOf(EarlierResearch.of(library, question, null), EarlierResearch.of(ResearchLibraryTool({ library }), question)).forEach {
            assertTrue(it, "About 900 dollars." in it && "https://a.example/p" in it && it.startsWith("Researched "))
        }
        assertTrue(library.all().single().uses > 0)
    }

    @Test fun whatWasWrittenBesideHisOwnFactsNeverGoesIntoASearch() = runBlocking {
        val library = library(true)
        assertEquals("", EarlierResearch.of(library, question, null))
        assertEquals("", EarlierResearch.of(ResearchLibraryTool({ library }), question))
    }

    @Test fun withoutALibraryOrWithABrokenOneTheResearchSimplyBegins() = runBlocking {
        assertEquals("", EarlierResearch.of(null as NativeTool?, question))
        assertEquals("", EarlierResearch.of(object : NativeTool {
            override val definition = ToolDefinition("research_library", "", JSONObject())
            override suspend fun execute(arguments: JSONObject): String = error("broken")
        }, question))
    }
}
