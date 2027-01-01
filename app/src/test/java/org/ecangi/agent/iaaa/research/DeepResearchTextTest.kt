package org.ecangi.agent.iaaa.research

import org.ecangi.agent.iaaa.ProviderFailure
import org.ecangi.agent.iaaa.ToolExecutionRecord
import org.ecangi.agent.iaaa.research.DeepResearchText.Cause
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** Owner's phone, 26 Dec 2026: "no pages retrieved" said neither why nor what to do. */
class DeepResearchTextTest {
    private fun search(output: String, ok: Boolean = true) = ToolExecutionRecord("s", "web_search", ok, output)
    private val found = search("""{"results":[{"url":"https://a.example/"}]}""")
    private val page = ToolExecutionRecord("p", "read_web_page", true,
        """{"success":true,"sourceId":"a","url":"https://a.example/","text":"words","httpCode":200}""")

    private val silent = ToolExecutionRecord("x", "deep_research_provider", false, "{}")
    private val down = """{"error":{"code":"SEARCH_UNAVAILABLE"}}"""
    private fun cause(vararg records: ToolExecutionRecord) = DeepResearchText.cause(records.toList())

    @Test fun theCauseComesFromTheReceipts() {
        assertEquals(Cause.MODEL, cause(silent))
        assertEquals(Cause.SEARCH_DOWN, cause(search(down, false)))
        assertEquals(Cause.NO_RESULTS, cause(search("""{"results":[]}""")))
        assertEquals(Cause.PAGES_UNREADABLE, cause(found))
        assertEquals(Cause.TOO_LITTLE, cause(found, page))
    }

    @Test fun everyCauseIsSaidInTheThreeLanguagesWithoutMixing() {
        for (cause in Cause.entries) {
            val texts = listOf("ar", "fr", "en").map { DeepResearchText.ending(cause, it) }
            assertEquals(3, texts.toSet().size)
            assertTrue(texts.drop(1).none { text -> text.any { it in '\u0600'..'\u06ff' } })
        }
        val short = DeepResearchGate.Coverage(3, listOf("كم الكلفة؟", "متى؟"))
        assertEquals("لم أجد جواباً كاملاً عن: كم الكلفة؟; متى؟", DeepResearchText.notice(3, short, "ar"))
        assertEquals("Aucune page n’a pu être lue pour cette recherche.", DeepResearchText.notice(0, short, "fr"))
        assertEquals("Nothing proves that this research is complete.", DeepResearchText.notice(2, null, "en"))
        assertEquals("Not fully answered: a\nSomething was found, but not established as the whole answer: b",
            DeepResearchText.notice(2, DeepResearchGate.Coverage(3, listOf("a"), listOf("b")), "en"))
    }

    @Test fun aSpentBudgetIsReportedAsItselfNotAsMissingPages() {
        val blocked = ProviderFailure.Unavailable("budget reached")
        assertThrows(ProviderFailure.Unavailable::class.java) { DeepResearchText.rethrowIfBlocked(blocked, 0) }
        DeepResearchText.rethrowIfBlocked(blocked, 2)
        DeepResearchText.rethrowIfBlocked(java.io.IOException("x"), 0)
        DeepResearchText.rethrowIfBlocked(null, 0)
    }
}
