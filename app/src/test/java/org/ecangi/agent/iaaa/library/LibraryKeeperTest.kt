package org.ecangi.agent.iaaa.library

import org.ecangi.agent.iaaa.AgentAnswer
import org.ecangi.agent.iaaa.ToolExecutionRecord
import org.ecangi.agent.iaaa.cite.CitedAnswerVerifier.Citation
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LibraryKeeperTest {
    private fun entry(vararg records: ToolExecutionRecord, question: String = "inverter price",
        quotes: List<Citation> = emptyList()) =
        LibraryKeeper.entry(LibraryKeeper.Asked("id", question, "p"), "The report", quotes,
            AgentAnswer("The report", records.toList(), 1), 5)

    @Test fun whatWasReadOnTheWebIsKeptWithItsPagesAndOnlyRealQuotes() {
        val (item, pages) = checkNotNull(entry(LibraryFixture.read(), LibraryFixture.read(), quotes = listOf(
            Citation(1, LibraryFixture.SOURCE, "An inverter costs 900 dollars"),
                Citation(2, LibraryFixture.SOURCE, "An inverter costs 90 dollars"),
            Citation(3, "unknown", "An inverter costs 900 dollars"))))
        assertEquals(1, pages.size)
        assertEquals(5L, pages.single().at)
        assertEquals(listOf("An inverter costs 900 dollars"), item.facts.map { it.quote })
        assertEquals("The report", item.report)
        assertFalse(item.personal)
    }

    @Test fun anAnswerWithoutTheWebIsNoResearch() {
        assertNull(entry())
        assertNull(entry(LibraryFixture.record("arithmetic")))
        assertNotNull(entry(LibraryFixture.record("web_search")))
    }

    @Test fun wordsOfHisMailNeverEnterButThePublicPagesDo() {
        val (item, pages) = checkNotNull(entry(LibraryFixture.read(), LibraryFixture.record("gmail_open")))
        assertEquals("", item.report)
        assertEquals(1, pages.size)
        assertNull(entry(LibraryFixture.record("web_search"), LibraryFixture.record("gmail_open")))
    }

    @Test fun aReportWrittenBesideHisRememberedFactsIsMarked() {
        assertTrue(checkNotNull(entry(LibraryFixture.read(), LibraryFixture.record("recall"))).first.personal)
        val open = { personal: Boolean -> LibraryFixture.record("research_library", JSONObject().put("personal",
            personal)) }
        assertTrue(checkNotNull(entry(LibraryFixture.read(), open(true))).first.personal)
        assertFalse(checkNotNull(entry(LibraryFixture.read(), open(false))).first.personal)
    }

    @Test fun aQuestionThatHoldsASecretIsNotKept() {
        assertNull(entry(LibraryFixture.read(), question = "my password is Zx9!kkQ2 what does the site say"))
    }

    @Test fun oneSharedWordIsChanceTwoAreNot() {
        val row = ResearchLibrary.row(LibraryFixture.item("a"), 1, 1)
        assertEquals(listOf(row), LibraryKeeper.near(listOf(row), "solar inverter cost now"))
        assertEquals(emptyList<LibraryRow>(), LibraryKeeper.near(listOf(row), "solar eclipse dates"))
    }
}
