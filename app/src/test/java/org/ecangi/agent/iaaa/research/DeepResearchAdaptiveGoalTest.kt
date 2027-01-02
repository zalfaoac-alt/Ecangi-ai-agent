package org.ecangi.agent.iaaa.research

import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.LLMProvider
import org.ecangi.agent.iaaa.ModelTurn
import org.ecangi.agent.iaaa.NativeTool
import org.ecangi.agent.iaaa.ToolDefinition
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.util.UUID

/** The model cannot synthesize salary data until the native tool actually returns its primary page. */
class DeepResearchAdaptiveGoalTest {
    private val question = "Conduct a deep study: list current research jobs and compare their salaries."
    private val year = LocalDate.now().year
    private val initial = "Alpha advertises a research analyst job."
    private val second = "Beta advertises a laboratory researcher job."
    private val salaryA = "In $year Alpha advertised a monthly salary of 1000 USD for a research analyst job."
    private val salaryB = "In $year Beta advertised a monthly salary of 1200 USD for a laboratory researcher job."
    private val pages = linkedMapOf("a" to initial, "b" to second, "c" to salaryA, "d" to salaryB)
    private val ids = pages.keys.associateWith { UUID.nameUUIDFromBytes(it.toByteArray()).toString() }

    private fun tool(name: String, action: (JSONObject) -> String) = object : NativeTool {
        override val definition = ToolDefinition(name, name, JSONObject())
        override suspend fun execute(arguments: JSONObject): String = action(arguments)
    }

    private class Trace {
        val search = mutableListOf<String>()
        var reviews = 0
        var reports = 0
    }

    private suspend fun run(trace: Trace, budget: Int, recoverable: Boolean): org.ecangi.agent.iaaa.AgentAnswer {
        val search = tool("web_search") { args ->
            val query = args.getString("query")
            trace.search += query
            val keys = when (query) {
                "initial jobs primary" -> listOf("a", "b")
                "test closure status" -> emptyList<String>()
                "primary employer salary notices" -> if (recoverable) listOf("c", "d") else emptyList()
                else -> error("Unexpected query")
            }
            JSONObject().put("results", JSONArray(keys.map { JSONObject().put("url", "https://$it.example/jobs") }))
                .toString()
        }
        val read = tool("read_web_page") { args ->
            val url = args.getString("url")
            val key = java.net.URI(url).host.substringBefore('.')
            JSONObject().put("success", true).put("httpCode", 200).put("url", url)
                .put("sourceId", ids.getValue(key)).put("text", pages.getValue(key))
                .put("declared", JSONObject().put("published", LocalDate.now().toString())).toString()
        }
        val model = object : LLMProvider {
            override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
                val p = messages.getJSONObject(messages.length() - 1).getString("content")
                return ModelTurn(when {
                    p.contains("EAGLE_GOAL_REVIEW_V1") -> {
                        trace.reviews++
                        val found = p.contains(salaryA) && p.contains(salaryB)
                        val goals = JSONArray().put(JSONObject().put("requestQuote", "list current research jobs")
                            .put("status", "covered").put("answerQuote", "$initial [1]").put(
                                "citations", JSONArray(listOf(1))))
                        goals.put(JSONObject().put("requestQuote", "compare their salaries")
                            .put("status", if (found) "covered" else "missing")
                            .put("answerQuote", if (found) "$salaryA [3]\n$salaryB [4]" else "")
                            .put("citations", JSONArray(if (found) listOf(3, 4) else emptyList<Int>())))
                        JSONObject().put("allExplicitGoalsAccountedFor", true).put("goals", goals).toString()
                    }
                    p.contains("Write the web searches") && p.contains("Still missing from the report") ->
                        """{"queries":[{"query":"primary employer salary notices","goal":"compare their salaries"}]}"""
                    p.contains("Write the web searches") ->
                        """{"queries":[{"query":"initial jobs primary","goal":"list current research jobs"},
                        {"query":"test closure status","goal":"counter-check inactive openings","purpose":"counter"}]}"""
                    p.contains("Extract every learning") -> JSONObject().put("learnings", JSONArray().apply {
                        for ((key, quote) in pages) if (p.contains(ids.getValue(key)) && p.contains(quote))
                            put(JSONObject().put("sourceId", ids.getValue(key)).put("text", quote).put("quote", quote))
                    }).put("followUps", JSONArray()).toString()
                    p.contains("Verified learnings") -> {
                        trace.reports++
                        val keys = if (p.contains(salaryA) && p.contains(salaryB))
                            listOf("a", "b", "c", "d") else listOf("a", "b")
                        JSONObject().put("mode", "research")
                            .put("answer", keys.mapIndexed { i, key -> "${pages.getValue(key)} [${i + 1}]" }
                                .joinToString("\n"))
                            .put("citations", JSONArray(keys.mapIndexed { i, key ->
                                JSONObject().put("n", i + 1).put("sourceId", ids.getValue(key)).put(
                                    "quote", pages.getValue(key))
                            })).toString()
                    }
                    "Split the request" in p || "Judge the state" in p || "Which of these pages" in p -> "{}"
                    else -> error("Unexpected model request")
                })
            }
        }
        return DeepResearchEngine(model, search, read,
            maxToolCalls = budget).runAccepted(question)
    }

    @Test fun missingGoalTriggersBoundedAdditionalResearchAndANewReport() = runBlocking {
        val trace = Trace()
        val answer = run(trace, 12, true)
        val text = JSONObject(answer.text).getString("answer")
        assertTrue(trace.search.contains("primary employer salary notices"))
        assertTrue(text.contains(salaryA) && text.contains(salaryB))
        assertEquals(2, trace.reports)
        assertEquals(2, trace.reviews)
        assertEquals(4, answer.researchEvidence?.distinctPages)
        assertEquals("", DeepResearchGate.notice(requireNotNull(answer.researchEvidence)))
    }

    @Test fun exhaustedToolBudgetDoesNotRetryOrInventTheMissingSalary() = runBlocking {
        val trace = Trace()
        val answer = run(trace, 4, true)
        val text = JSONObject(answer.text).getString("answer")
        assertFalse(trace.search.contains("primary employer salary notices"))
        assertFalse(text.contains(salaryA))
        assertTrue(DeepResearchGate.notice(requireNotNull(answer.researchEvidence)).isNotBlank())
    }

    @Test fun unavailableAdditionalEvidenceStopsAfterOneRecoveryRound() = runBlocking {
        val trace = Trace()
        val answer = run(trace, 12, false)
        assertEquals(1, trace.search.count { it == "primary employer salary notices" })
        assertEquals(1, trace.reports)
        assertFalse(JSONObject(answer.text).getString("answer").contains(salaryA))
        assertTrue(DeepResearchGate.notice(requireNotNull(answer.researchEvidence)).contains("compare their salaries"))
    }
}
