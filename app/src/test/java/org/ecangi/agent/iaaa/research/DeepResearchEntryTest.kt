package org.ecangi.agent.iaaa.research

import org.ecangi.agent.iaaa.mind.MindNote
import org.ecangi.agent.iaaa.mind.OwnerRequest.Limit
import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.*
import org.ecangi.agent.iaaa.cognitive.DeepThinking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertTrue
import org.junit.Test

class DeepResearchEntryTest {
    private fun tool(name: String, run: (JSONObject) -> String) = object : NativeTool {
        override val definition = ToolDefinition(name, name, JSONObject("""{"type":"object"}"""))
        override suspend fun execute(arguments: JSONObject) = run(arguments)
    }

    private suspend fun dispatch(argument: String?, question: String, note: NativeToolCall? = null): Pair<AgentAnswer,
        List<String>> {
        val observed = mutableListOf<String>()
        var first = true
        val provider = object : LLMProvider {
            override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
                val last = messages.getJSONObject(messages.length() - 1).getString("content")
                if (first) {
                    first = false
                    if (argument != null) return ModelTurn(null, listOfNotNull(note, NativeToolCall(
                        "r", "think_deeply", argument)))
                }
                return ModelTurn(when {
                    last.contains("Write the web searches") -> """{"queries":[{"query":"port growth","goal":"initial"},{"query":"port decline","goal":"against","purpose":"counter"}]}"""
                    else -> """{"mode":"chat","answer":"Research report.","citations":[]}"""
                })
            }
        }
        val search = tool("web_search") { args ->
            observed += args.optString("purpose")
            """{"results":[]}"""
        }
        val available = listOf(MindNote.tool, DeepThinking.Tool(), search,
            tool("read_web_page") { error("No URLs to read") })
        val response = NativeToolOrchestrator(provider, available,
            available.associate { it.definition.name to ToolPermission.READ_ONLY }, allowModules = false)
            .run(question, envelopeMode = true)
        return response to observed
    }

    @Test fun modelRequestLaunchesRealSearchIncludingTheCounterCall() = runBlocking {
        val (_, calls) = dispatch("""{"reason":"needs sources","research":true}""", "الميناء")
        assertTrue("The real search tool must see a counter-purpose dispatch, not merely model prose.",
            "counter" in calls)
    }

    @Test fun lexicalCueWithoutModelRequestAndNonBooleanRequestDoNotLaunch() = runBlocking {
        assertTrue(dispatch(null, "أجرِ دراسة معمقة عن الميناء").second.isEmpty())
        assertTrue(dispatch("""{"reason":"ordinary","research":false}""", "أجرِ دراسة معمقة عن الميناء").second.isEmpty())
        assertTrue(dispatch("""{"reason":"malformed","research":"true"}""", "أجرِ دراسة معمقة عن الميناء").second.isEmpty())
    }

    @Test fun ownerNoWebBoundaryCannotBeOverriddenByModel() = runBlocking {
        assertTrue(dispatch("""{"reason":"needs outside sources","research":true}""",
            "Do not search the web. Use only the supplied data.",
            MindNote.limit(Limit.NO_WEB, "Do not search the web")).second.isEmpty())
    }
}
