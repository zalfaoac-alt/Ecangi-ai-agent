package org.ecangi.agent.iaaa.research

import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.AgentAnswer
import org.ecangi.agent.iaaa.LLMProvider
import org.ecangi.agent.iaaa.ModelTurn
import org.ecangi.agent.iaaa.NativeTool
import org.ecangi.agent.iaaa.ToolDefinition
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Frozen public-web fixture. The request explicitly has two deliverables.
 * Four unique pages and a counter query are deliberately not sufficient for either goal quality or synthesis.
 */
class DeepResearchGoalOutcomeTest {
    private val request = "Conduct a deep study of the fictional region: list current research jobs AND compare " +
        "their salaries."
    private val body = mapOf(
        "a" to "Alpha currently advertises a research analyst job.",
        "b" to "Beta currently advertises a laboratory researcher job.",
        "c" to "Gamma currently advertises a research assistant job.",
        "d" to "Delta currently advertises a data researcher job."
    )
    private val links = body.keys.associateWith { "https://$it.example/jobs" }
    private val sourceIds = body.keys.associateWith {
        java.util.UUID.nameUUIDFromBytes(it.toByteArray(Charsets.UTF_8)).toString()
    }

    private fun tool(name: String, action: (JSONObject) -> String) = object : NativeTool {
        override val definition = ToolDefinition(name, name, JSONObject())
        override suspend fun execute(arguments: JSONObject): String = action(arguments)
    }

    private suspend fun run(
        failSynthesis: Boolean = false,
        reviewReply: String? = null,
        salaryEvidence: Boolean = false,
        dateEvidence: Boolean = false
    ): AgentAnswer {
        val evidence = if (salaryEvidence) body + mapOf(
            "a" to "Alpha currently advertises a research analyst job at 1000 USD monthly.",
            "b" to "Beta currently advertises a laboratory researcher job at 1200 USD monthly."
        ) else body
        val search = tool("web_search") { args ->
            val ids = when (args.optString("query")) {
                "current jobs direct employers" -> listOf("a", "b")
                "current jobs second employers" -> listOf("c", "d")
                else -> emptyList<String>()
            }
            JSONObject().put("results", JSONArray(ids.map { JSONObject().put("url", links.getValue(it)) })).toString()
        }
        val read = tool("read_web_page") { args ->
            val url = args.getString("url")
            val id = links.entries.single { it.value == url }.key
            JSONObject().put("url", url).put("success", true).put("httpCode", 200)
                .put("sourceId", sourceIds.getValue(id)).put("text", evidence.getValue(id)).apply {
                    if (dateEvidence) put("declared", JSONObject()
                        .put("published", java.time.LocalDate.now().toString()))
                }.toString()
        }
        val provider = object : LLMProvider {
            override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
                val p = messages.getJSONObject(messages.length() - 1).getString("content")
                return ModelTurn(when {
                    p.contains("EAGLE_GOAL_REVIEW_V1") -> reviewReply ?: error("No goal assessment fixture")
                    p.contains("Write the web searches") -> """{"queries":[
                        {"query":"current jobs direct employers","goal":"find current jobs"},
                        {"query":"current jobs second employers","goal":"find other current jobs"},
                        {"query":"are the openings inactive","goal":"test whether openings are inactive","purpose":"counter"}]}"""
                    p.contains("Extract every learning") -> JSONObject().put("learnings", JSONArray().apply {
                        for ((id, quote) in evidence) if (p.contains(links.getValue(id)))
                            put(JSONObject().put("sourceId", sourceIds.getValue(id)).put("text", quote).put(
                                "quote", quote))
                    }).put("followUps", JSONArray()).toString()
                    p.contains("Verified learnings") -> {
                        if (failSynthesis) throw java.io.IOException("synthetic synthesis failure")
                        val ids = if (salaryEvidence) listOf("a", "b") else listOf("a")
                        JSONObject().put("mode", "research").put("answer",
                            ids.mapIndexed { i, id -> evidence.getValue(id) + " [${i + 1}]" }.joinToString("\n"))
                            .put("citations", JSONArray(ids.mapIndexed { i, id ->
                                JSONObject().put("n", i + 1).put("sourceId", sourceIds.getValue(id)).put(
                                    "quote", evidence.getValue(id))
                            })).toString()
                    }
                    else -> error("Unscripted model request")
                })
            }
        }
        return DeepResearchEngine(provider, search, read)
            .runAccepted(request)
    }

    @Test fun fourSourceReceiptsCannotHideAnUnansweredExplicitDeliverable() = runBlocking {
        val answer = run()
        val evidence = requireNotNull(answer.researchEvidence)
        assertEquals(4, evidence.distinctPages)
        assertTrue(evidence.counterExecuted)
        assertTrue(JSONObject(answer.text).getString("answer").contains("Alpha"))
        assertTrue("Missing salary comparison must be explicitly disclosed by the native completion gate",
            DeepResearchGate.notice(evidence).isNotBlank())
    }

    @Test fun fourSourceReceiptsCannotCertifyAnUnavailableSynthesis() = runBlocking {
        val answer = run(failSynthesis = true)
        val evidence = requireNotNull(answer.researchEvidence)
        assertEquals(4, evidence.distinctPages)
        assertTrue(JSONObject(answer.text).getString("answer").contains("A synthesis was unavailable"))
        assertTrue("Synthesis failure must remain incomplete even when procedural page count is met",
            DeepResearchGate.notice(evidence).isNotBlank())
    }

    @Test fun explicitMissingDeliverableIsIdentifiedNotMerelyMarkedUnknown() = runBlocking {
        val report = """{"goals":[
            {"requestQuote":"list current research jobs","status":"covered",
             "answerQuote":"Alpha currently advertises a research analyst job. [1]","citations":[1]},
            {"requestQuote":"compare their salaries","status":"missing","answerQuote":"","citations":[]}
        ],"allExplicitGoalsAccountedFor":true}"""
        val evidence = requireNotNull(run(reviewReply = report).researchEvidence)
        assertTrue("Native outcome must identify the actual missing requested deliverable",
            DeepResearchGate.notice(evidence).contains("compare their salaries"))
    }

    @Test fun completeEvidenceAndValidGoalAssessmentDoNotAlwaysProduceAWarning() = runBlocking {
        val a = "Alpha currently advertises a research analyst job at 1000 USD monthly. [1]"
        val b = "Beta currently advertises a laboratory researcher job at 1200 USD monthly. [2]"
        val report = JSONObject().put("allExplicitGoalsAccountedFor", true).put("goals", JSONArray()
            .put(JSONObject().put("requestQuote", "list current research jobs").put("status", "covered")
                .put("answerQuote", a).put("citations", JSONArray(listOf(1))))
            .put(JSONObject().put("requestQuote", "compare their salaries").put("status", "covered")
                .put("answerQuote", "$a\n$b").put("citations", JSONArray(listOf(1, 2))))).toString()
        val answer = run(reviewReply = report, salaryEvidence = true, dateEvidence = true)
        val evidence = requireNotNull(answer.researchEvidence)
        assertEquals(4, evidence.distinctPages)
        assertEquals("", DeepResearchGate.notice(evidence))
        val undated = requireNotNull(run(reviewReply = report, salaryEvidence = true).researchEvidence)
        assertTrue("Undated current salary claims must not pass the goal gate",
            DeepResearchGate.notice(undated).isNotBlank())
    }

    @Test fun reviewerCannotInventAReportPassageOrCitationToCertifyTheGoal() = runBlocking {
        val report = """{"goals":[
            {"requestQuote":"list current research jobs","status":"covered",
             "answerQuote":"Alpha currently advertises a research analyst job. [1]","citations":[1]},
            {"requestQuote":"compare their salaries","status":"covered",
             "answerQuote":"Alpha pays more than Beta. [9]","citations":[9]}
        ],"allExplicitGoalsAccountedFor":true}"""
        val evidence = requireNotNull(run(reviewReply = report).researchEvidence)
        assertTrue("A fabricated report passage or citation cannot establish coverage",
            DeepResearchGate.notice(evidence).isNotBlank())
    }
}
