package org.ecangi.agent.iaaa

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

class ReadsTogetherTest {
    private fun search(id: String, query: String) = NativeToolCall(
        id, "web_search", JSONObject().put("query", query).toString())
    private fun of(vararg calls: NativeToolCall, seen: Set<String> = emptySet(), prompt: String = "q") =
        ReadsTogether.of(calls.toList(), seen, RunPolicy(prompt)) { true }.map { it.id }

    @Test fun onlyNewPublicReadsAtTheStartOfABatchGoOutTogether() {
        val other = NativeToolCall("x", "remember", "{}")
        assertEquals(listOf("a", "b"), of(search("a", "one"), search("b", "two")))
        assertEquals(emptyList<String>(), of(search("a", "one")))
        assertEquals(emptyList<String>(), of(search("a", "one"), search("b", "one")))
        assertEquals(emptyList<String>(), of(search("a", "one"), other, search("b", "two")))
        val one = search("a", "one")
        assertEquals(emptyList<String>(), of(one, search("b", "two"), seen = setOf(one.name + ":" + one.arguments)))
        assertEquals(emptyList<String>(), ReadsTogether.of(listOf(one, search("b", "two")), emptySet(),
            RunPolicy("q")) { false })
    }

    /**
     * With a file of his in the request a page address the model made up waits for his yes, so it is not fetched
     * ahead.
     */
    @Test fun whatNeedsHisYesIsNeverFetchedAhead() {
        val pages = listOf("a", "b").map { NativeToolCall(it, "read_web_page", JSONObject()
            .put("url", "https://x.example/$it").toString()) }
        val policy = RunPolicy("q")
        policy.observe("recall", ToolExecutionRecord("r", "recall", true, "{}", transportSuccess = true))
        assertEquals(emptyList<NativeToolCall>(), ReadsTogether.of(pages, emptySet(), policy) { true })
        assertEquals(pages, ReadsTogether.of(pages, emptySet(), RunPolicy("q")) { true })
    }

    /** Each search waits for the other to have begun: one after the other this would never end. */
    @Test fun aBatchIsFetchedAtOnceRunOnceEachAndAnsweredInOrder() = runBlocking {
        val begun = mapOf("one" to CompletableDeferred<Unit>(), "two" to CompletableDeferred())
        val runs = java.util.concurrent.CopyOnWriteArrayList<String>()
        val tool = object : NativeTool {
            override val definition = ToolDefinition("web_search", "search", JSONObject())
            override suspend fun execute(arguments: JSONObject): String {
                val query = arguments.getString("query")
                runs += query
                begun.getValue(query).complete(Unit)
                begun.values.forEach { it.await() }
                return JSONObject().put("success", true).put("results", JSONArray()).put("query", query).toString()
            }
        }
        val provider = object : LLMProvider {
            var calls = 0
            override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String) =
                if (calls++ == 0) ModelTurn(null, listOf(search("a", "one"), search("b", "two"))) else ModelTurn("done")
        }
        val answer = withTimeout(10_000) {
            NativeToolOrchestrator(provider, listOf(tool), mapOf("web_search" to ToolPermission.READ_ONLY)).run("q")
        }
        assertEquals(listOf("one", "two"), runs.sorted())
        assertEquals(listOf("one", "two"), answer.toolResults.map { JSONObject(it.output).getString("query") })
    }
}
