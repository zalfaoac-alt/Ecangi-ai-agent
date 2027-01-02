package org.ecangi.agent.iaaa.research

import org.ecangi.agent.iaaa.ToolExecutionRecord
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

class DeepResearchGateTest {
    private fun page(id: Int, url: String = "https://port$id.example/report", text: String = "Actual page $id",
                     success: Boolean = true, code: Int = 200) =
        ToolExecutionRecord("p$id", "read_web_page", success, JSONObject().put("url", url).put("text", text)
            .put("httpCode", code).put("success", success).put("sourceId", "s$id").toString())
    private fun search(purpose: String?, success: Boolean = true) =
        ToolExecutionRecord("q", "web_search", success, """{"results":[],"purpose":"counter"}""", purpose = purpose)

    private fun status(records: List<ToolExecutionRecord>, plan: DeepResearchGate.Coverage?) =
        DeepResearchGate.assess(records).also { it.plan = plan }.status
    private val whole = DeepResearchGate.Coverage(3, emptyList())

    /** One official page may answer a question; forty pages may leave a part of it open. */
    @Test fun completeMeansEveryPartIsAnsweredFromPagesThatWereRead() {
        assertEquals(DeepResearchGate.Status.COMPLETE, status(listOf(page(1)), whole))
        assertEquals(DeepResearchGate.Status.PARTIAL, status((1..40).map { page(it) } + search("counter"),
            DeepResearchGate.Coverage(3, listOf("how much"))))
        assertEquals(DeepResearchGate.Status.PARTIAL, status((1..4).map { page(it) } + search("counter"), null))
        assertEquals(DeepResearchGate.Status.PARTIAL, status(listOf(page(1)), DeepResearchGate.Coverage(
            0, emptyList())))
    }

    @Test fun pagesThatWereNotReadAnswerNothing() {
        val failed = listOf(page(3, success = false, code = 404), page(4, text = " \n "))
        assertEquals(DeepResearchGate.Status.INSUFFICIENT_EVIDENCE, status(failed + search("counter"), whole))
        assertEquals(2, DeepResearchGate.assess(failed + page(1) + page(2)).distinctPages)
    }

    @Test fun theNoticeNamesWhatStayedOpen() {
        val evidence = DeepResearchGate.assess(listOf(page(1))).also {
            it.plan = DeepResearchGate.Coverage(2, listOf("how much")); it.lang = "en" }
        assertEquals(true, "Not fully answered: how much" in DeepResearchGate.notice(evidence))
    }

    @Test fun repeatedAndAliasedSourcesCountOnlyOnceWithoutDiscardingMaterialQueries() {
        val records = listOf(page(1, "https://PORT.example:443/r?view=full&utm_source=a#part", "Copy text"),
            page(2, "https://port.example/r?fbclid=x&view=full", "Changed text"),
            page(3, "https://mirror.example/r", " Copy\n text "), page(4, "https://port.example/r?view=short"))
        assertEquals(2, DeepResearchGate.assess(records).distinctPages)
    }

    @Test fun researchPromptAloneCannotPassAcceptanceGate() {
        val modelText = ToolExecutionRecord("thought", "think_deeply", true, """{"mode":"deep","answer":"I read four pages","status":"COMPLETE"}""")
        assertEquals(0, DeepResearchGate.assess(listOf(modelText)).distinctPages)
        assertEquals(DeepResearchGate.Status.INSUFFICIENT_EVIDENCE, DeepResearchGate.assess(listOf(modelText)).status)
    }

    @Test fun malformedCounterStatusCannotCertifyCompletedResearch() {
        val bad = ToolExecutionRecord("q", "web_search", true,
            """{"results":[],"success":"false"}""", purpose = "counter")
        assertEquals(DeepResearchGate.Status.PARTIAL, DeepResearchGate.assess((1..4).map { page(it) } + bad).status)
    }

    @Test fun whatNobodyCouldJudgeIsNotCompleteAndAPagePartlyReadIsNamed() {
        val unsure = DeepResearchGate.Coverage(2, emptyList(), listOf("how much"))
        assertEquals(DeepResearchGate.Status.PARTIAL, status(listOf(page(1)), unsure))
        val whole = DeepResearchGate.assess(listOf(page(1))).also { it.plan = whole
            it.partlyRead = listOf("a.example"); it.lang = "en" }
        assertEquals(DeepResearchGate.Status.COMPLETE, whole.status)
        assertEquals("Only part of the page could be read on: a.example", DeepResearchGate.notice(whole))
        assertEquals("", DeepResearchGate.unread(JSONObject().put("text", "all of it")))
        assertEquals("its end, because it is too long; pages without readable words: 2, 5",
            DeepResearchGate.unread(JSONObject()
            .put("truncated", true).put("text", "words\n\n[Pages without readable words: 2, 5]")))
    }
}
