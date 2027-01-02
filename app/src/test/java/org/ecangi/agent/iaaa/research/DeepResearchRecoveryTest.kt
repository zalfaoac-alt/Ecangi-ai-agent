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
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Frozen synthetic public web. No live provider, no credentials and no paid requests. */
class DeepResearchRecoveryTest {
    private val quote = "The fictional employer advertises a research analyst position in Lebanon."
    private val question = "Conduct a deep multi-source study of research analyst vacancies in Lebanon."

    private class WebTool(name: String, val handler: (JSONObject) -> String) : NativeTool {
        val calls = mutableListOf<JSONObject>()
        override val definition = ToolDefinition(name, name, JSONObject("""{"type":"object"}"""))
        override suspend fun execute(arguments: JSONObject): String {
            calls += JSONObject(arguments.toString())
            return handler(arguments)
        }
    }

    private fun results(vararg hosts: String) = JSONObject().put("results", JSONArray().also { rows ->
        hosts.forEach { rows.put(JSONObject().put("url", "https://$it.example/jobs")) }
    }).toString()

    private fun pages(vararg failed: String) = WebTool("read_web_page") { args ->
        val url = args.getString("url")
        val host = java.net.URI(url).host.substringBefore('.')
        JSONObject().put("url", url).put("success", host !in failed).put("httpCode", if (host in failed) 503 else 200)
            .put("sourceId", host).put("text", if (host in failed) "" else "$quote Source: fictional $host.").toString()
    }

    private inner class Model(
        private val initial: List<String>,
        private val emptySynthesisOnce: Boolean = false,
        private val blockedSynthesis: Boolean = false
    ) : LLMProvider {
        var synthesisAttempts = 0
        private fun learnings(prompt: String): String {
            val rows = JSONArray()
            Regex("sourceId: (\\S+)").findAll(prompt).map { it.groupValues[1] }.distinct().forEach { id ->
                rows.put(JSONObject().put("text", quote).put("sourceId", id).put("quote", quote))
            }
            return JSONObject().put("learnings", rows).put("followUps", JSONArray()).toString()
        }

        private fun queries(prompt: String): String {
            val queries = if (prompt.contains("Current direction")) listOf("different source") else initial
            return JSONObject().put("queries", JSONArray().also { rows ->
                queries.forEach { rows.put(JSONObject().put("query", it).put("goal", "vacancies")) }
            }).toString()
        }

        override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
            val prompt = messages.getJSONObject(messages.length() - 1).getString("content")
            return ModelTurn(when {
                prompt.contains("Verified learnings") -> {
                    synthesisAttempts++
                    if (blockedSynthesis) throw org.ecangi.agent.iaaa.ProviderFailure.Unavailable(
                        "synthetic budget block")
                    if (emptySynthesisOnce && synthesisAttempts == 1) return ModelTurn(null)
                    val id = Regex("sourceId: (\\S+)").find(prompt)!!.groupValues[1]
                    JSONObject().put("mode", "research").put("answer", "The employer advertises the position [1].")
                        .put("citations", JSONArray().put(JSONObject().put("n", 1).put("sourceId", id)
                            .put("quote", quote))).toString()
                }
                prompt.contains("Extract every learning") -> learnings(prompt)
                prompt.contains("Write the web searches") -> queries(prompt)
                "Which of these pages" in prompt -> """{"read":[1,2,3,4]}"""
                "Split the request" in prompt || "Judge the state" in prompt -> "{}"
                else -> error("Unexpected synthetic model prompt")
            })
        }
    }

    @Test fun repeatedResultsDoNotLoseUnattemptedPagesWhenReadLimitIsReached() = runBlocking {
        val search = WebTool("web_search") { results("a", "b", "c", "d") }
        val read = pages("a")
        val answer = DeepResearchEngine(Model(listOf("primary jobs", "alternative jobs")), search, read).runAccepted(
            question)
        assertEquals(listOf("a", "b", "c", "d"), read.calls.map { java.net.URI(it.getString("url"))
            .host.substringBefore('.') })
        assertEquals(3, answer.researchEvidence?.distinctPages)
    }

    @Test fun noReadablePagesTriggersDistinctRecoverySearchWithinExistingBudget() = runBlocking {
        val search = WebTool("web_search") { args ->
            if (args.getString("query") == "primary jobs") results("a") else results("b")
        }
        val read = pages("a")
        val answer = DeepResearchEngine(Model(listOf("primary jobs")), search, read).runAccepted(question)
        assertEquals(listOf("primary jobs", "different source"), search.calls.map { it.getString("query") })
        assertEquals(1, answer.researchEvidence?.distinctPages)
        assertTrue(JSONObject(answer.text).getString("answer").contains("advertises"))
    }

    @Test fun acknowledgedEmptySynthesisRetriesOnCollectedEvidenceWithoutReSearching() = runBlocking {
        val search = WebTool("web_search") { results("a") }
        val read = pages()
        val model = Model(listOf("primary jobs"), emptySynthesisOnce = true)
        val answer = DeepResearchEngine(model, search, read).runAccepted(question)
        assertEquals(2, model.synthesisAttempts)
        assertEquals(1, search.calls.size)
        assertEquals(1, read.calls.size)
        assertTrue(JSONObject(answer.text).getString("answer").contains("advertises"))
        assertFalse(JSONObject(answer.text).getString("answer").contains("A synthesis was unavailable"))
    }
    @Test fun providerPolicyBlockNeverRetriesSynthesisOrResearch() = runBlocking {
        val search = WebTool("web_search") { results("a") }
        val read = pages()
        val model = Model(listOf("primary jobs"), blockedSynthesis = true)
        val answer = DeepResearchEngine(model, search, read).runAccepted(question)
        assertEquals(1, model.synthesisAttempts)
        assertEquals(1, search.calls.size)
        assertEquals(1, read.calls.size)
        assertNotEquals(DeepResearchGate.Status.COMPLETE, answer.researchEvidence?.status)
    }
}
