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

    @Test fun requiresFourDistinctFetchedPagesAndExecutedCounter() {
        val pages = (1..4).map { page(it) }
        assertEquals(DeepResearchGate.Status.PARTIAL, DeepResearchGate.assess(pages + search(null)).status)
        assertEquals(DeepResearchGate.Status.PARTIAL, DeepResearchGate.assess(pages + search("counter", false)).status)
        assertEquals(DeepResearchGate.Status.COMPLETE, DeepResearchGate.assess(pages + search("counter")).status)
    }

    @Test fun fourUrlsButTwoValidPagesCannotCompleteResearch() {
        val pages = listOf(page(1), page(2), page(3, success = false, code = 404), page(4, text = " \n "))
        assertEquals(2, DeepResearchGate.assess(pages + search("counter")).distinctPages)
        assertEquals(DeepResearchGate.Status.INSUFFICIENT_EVIDENCE,
            DeepResearchGate.assess(pages + search("counter")).status)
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

}
