package org.ecangi.agent.iaaa.creative

import org.junit.Assert.assertEquals
import org.junit.Test

class InsightParsingTest {
    @Test fun aJsonArrayInsideProseIsRead() {
        assertEquals(listOf("a", "b"), InsightParsing.stringList("إليك: [\"a\", \"b\"] شكرًا"))
    }
    @Test fun malformedReplyGivesNothing() {
        assertEquals(emptyList<String>(), InsightParsing.stringList("لا JSON هنا"))
        assertEquals(emptyList<Insight>(), InsightParsing.insights("[ broken"))
        assertEquals(emptyList<Insight>(), InsightParsing.insights(null))
    }
    @Test fun insightsKeepTheirSources() {
        val r = InsightParsing.insights("[{\"claim\":\"c\",\"sources\":[\"S1\"],\"action\":\"افعل\"}]")
        assertEquals(listOf(Insight("c", listOf("S1"), "افعل")), r)
    }
    @Test fun queryIsOneCleanLine() {
        assertEquals("abc", InsightParsing.query("\"abc\"\nextra", "x"))
        assertEquals("fallback", InsightParsing.query("   ", "fallback"))
    }
    @Test fun searchResultsBecomeFindingsWithStableIds() {
        val json = """{"results":[{"title":"T","url":"https://a.example","snippet":"s"},{"title":"no url"}]}"""
        val ids = mutableMapOf<String, String>()
        val f = InsightParsing.findings(json) { u -> ids.getOrPut(u) { "S${ids.size + 1}" } }
        assertEquals(listOf(Finding("S1", "T", "https://a.example", "s")), f)
    }
    @Test fun brokenSearchOutputGivesNoFindings() {
        assertEquals(emptyList<Finding>(), InsightParsing.findings("not json") { "x" })
    }
}
