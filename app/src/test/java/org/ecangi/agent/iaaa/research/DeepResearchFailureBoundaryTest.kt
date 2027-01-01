package org.ecangi.agent.iaaa.research

import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.LLMProvider
import org.ecangi.agent.iaaa.ModelTurn
import org.ecangi.agent.iaaa.NativeTool
import org.ecangi.agent.iaaa.ProviderFailure
import org.ecangi.agent.iaaa.ToolDefinition
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

/** Direct engine witnesses for the independent source-path findings. No real web, network or provider spend. */
class DeepResearchFailureBoundaryTest {
    private val question = "Conduct a deep study of synthetic research jobs."
    private val quote = "The synthetic employer advertises a research analyst position."
    private val evidenceId = UUID.nameUUIDFromBytes("a".toByteArray()).toString()

    private class Trace {
        val searches = mutableListOf<String>()
        val reads = mutableListOf<String>()
        var extractionCalls = 0
        var synthesisCalls = 0
        var afterTerminalModelCalls = 0
        var terminal = false
    }

    private fun tool(name: String, action: (JSONObject) -> String) = object : NativeTool {
        override val definition = ToolDefinition(name, name, JSONObject())
        override suspend fun execute(arguments: JSONObject): String = action(arguments)
    }

    private fun search(trace: Trace, handler: (String) -> List<String>) = tool("web_search") { args ->
        val query = args.getString("query")
        trace.searches += query
        JSONObject().put("results", JSONArray(handler(query).map { JSONObject().put("url", "https://$it.example/jobs") }))
            .toString()
    }

    private fun read(trace: Trace, failed: Set<String> = emptySet()) = tool("read_web_page") { args ->
        val url = args.getString("url")
        val key = java.net.URI(url).host.substringBefore('.')
        trace.reads += key
        JSONObject().put("url", url).put("sourceId", UUID.nameUUIDFromBytes(key.toByteArray()).toString())
            .put("httpCode", if (key in failed) 503 else 200).put("success", key !in failed)
            .put("text", if (key in failed) "" else "$quote Source $key.").toString()
    }

    private fun scripted(trace: Trace, initial: List<String>, transient: Boolean = false,
                         terminal: Boolean = false, emptyDraft: Boolean = false) = object : LLMProvider {
        override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
            if (trace.terminal) trace.afterTerminalModelCalls++
            val prompt = messages.getJSONObject(messages.length() - 1).getString("content")
            return ModelTurn(when {
                prompt.contains("Write up to") -> JSONObject().put("queries", JSONArray(
                    (if (prompt.contains("Current direction")) listOf("recovery query") else initial)
                        .map { JSONObject().put("query", it).put("goal", "find jobs") })).toString()
                prompt.contains("Extract up to 5 learnings") -> {
                    trace.extractionCalls++
                    if (transient && trace.extractionCalls == 1) throw java.io.IOException("temporary synthetic outage")
                    if (terminal && trace.extractionCalls == 2) {
                        trace.terminal = true
                        throw ProviderFailure.LastTry()
                    }
                    val id = Regex("sourceId: (\\S+)").find(prompt)!!.groupValues[1]
                    JSONObject().put("learnings", JSONArray().put(JSONObject().put("sourceId", id)
                        .put("text", quote).put("quote", quote))).put("followUps", JSONArray()).toString()
                }
                prompt.contains("Verified learnings") -> {
                    trace.synthesisCalls++
                    if (emptyDraft && trace.synthesisCalls == 1) return ModelTurn(null)
                    val id = Regex("sourceId: (\\S+)").find(prompt)!!.groupValues[1]
                    JSONObject().put("mode", "research").put("answer", "$quote [1]")
                        .put("citations", JSONArray().put(JSONObject().put("n", 1).put("sourceId", id).put("quote", quote)))
                        .toString()
                }
                else -> error("No other simulated calls")
            })
        }
    }

    @Test fun terminalExtractionCannotDispatchPendingQueriesOrSynthesis() = runBlocking {
        val trace = Trace()
        val model = scripted(trace, listOf("first query", "second query", "third query"), terminal = true)
        val web = search(trace) { q -> listOf(q.substringBefore(' ')) }
        val answer = DeepResearchEngine(model, web, read(trace), breadth = 3, depth = 1, pagesPerQuery = 1)
            .runAccepted(question)
        // All searches of one stage come before the first extraction; after the refusal nothing more is asked.
        assertEquals(listOf("first query", "second query", "third query"), trace.searches)
        assertEquals(2, trace.extractionCalls)
        assertEquals(0, trace.synthesisCalls)
        assertEquals(0, trace.afterTerminalModelCalls)
        assertTrue(JSONObject(answer.text).getString("answer").contains(quote))
        assertTrue(DeepResearchGate.notice(requireNotNull(answer.researchEvidence)).isNotBlank())
    }

    @Test fun acknowledgedEmptySynthesisAfterSuccessfulRecoveryIsRetriedOnce() = runBlocking {
        val trace = Trace()
        val model = scripted(trace, listOf("initial query"), transient = true, emptyDraft = true)
        val web = search(trace) { q -> if (q == "initial query") listOf("initial") else listOf("a") }
        val answer = DeepResearchEngine(model, web, read(trace), breadth = 1, depth = 2, pagesPerQuery = 1)
            .runAccepted(question)
        assertEquals(listOf("initial query", "recovery query"), trace.searches)
        assertEquals(2, trace.synthesisCalls)
        assertTrue(JSONObject(answer.text).getJSONArray("citations").toString().contains(evidenceId))
    }

    @Test fun failedReadsDoNotExhaustSuccessfulPageTargetBeforeValidCandidate() = runBlocking {
        val trace = Trace()
        val model = scripted(trace, listOf("initial query"))
        val answer = DeepResearchEngine(model, search(trace) { listOf("bad-one", "bad-two", "a") },
            read(trace, setOf("bad-one", "bad-two")), breadth = 1, depth = 1,
            pagesPerQuery = 2, maxToolCalls = 5).runAccepted(question)
        assertEquals(listOf("bad-one", "bad-two", "a"), trace.reads)
        assertEquals(1, answer.researchEvidence?.distinctPages)
        assertTrue(JSONObject(answer.text).getString("answer").contains(quote))
    }
}
