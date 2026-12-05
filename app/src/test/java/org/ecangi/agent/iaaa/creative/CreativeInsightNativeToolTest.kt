package org.ecangi.agent.iaaa.creative

import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.LLMProvider
import org.ecangi.agent.iaaa.ModelTurn
import org.ecangi.agent.iaaa.NativeTool
import org.ecangi.agent.iaaa.ToolDefinition
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CreativeInsightNativeToolTest {
    /** Answers each step by its instruction, so the test exercises the real reasoner parsing. */
    private class ScriptedProvider(val synthesis: String) : LLMProvider {
        override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
            val user = messages.getJSONObject(1).getString("content")
            val text = when {
                user.contains("هل تدعم") -> "{\"supported\": true}"
                user.contains("المصادر") -> synthesis
                user.contains("الافتراضات") && !user.contains("اقلب") -> "[\"يجب أن يدفع الزبون\"]"
                user.contains("اقلب") -> "[\"لا يجب أن يدفع الزبون\"]"
                user.contains("استعلام") -> "subscription pricing"
                else -> "[]"
            }
            return ModelTurn(text)
        }
    }

    private class FakeSearch(val failing: Boolean = false) : NativeTool {
        val queries = mutableListOf<String>()
        override val definition = ToolDefinition("web_search", "", JSONObject())
        override suspend fun execute(arguments: JSONObject): String {
            queries.add(arguments.getString("query"))
            if (failing) return JSONObject().put("results", JSONArray()).toString()
            return JSONObject().put("results", JSONArray().put(
                JSONObject().put("title", "Source").put("url", "https://a.example").put("snippet", "fact"))).toString()
        }
    }

    @Test fun groundedInsightsAreReturnedWithTheirSources() = runBlocking {
        val tool = CreativeInsightNativeTool(ScriptedProvider("[{\"claim\":\"باقة اشتراك شهرية للزبائن الدائمين\",\"sources\":[\"S1\"],\"action\":\"جرّب\"}]"), FakeSearch())
        val out = JSONObject(tool.execute(JSONObject().put("goal", "زيادة المبيعات")))
        assertEquals("insights", out.getString("status"))
        assertEquals("باقة اشتراك شهرية للزبائن الدائمين", out.getJSONArray("insights").getJSONObject(0).getString("claim"))
        assertEquals("https://a.example", out.getJSONObject("sources").getString("S1"))
    }

    @Test fun ungroundedInsightsAreRemovedAndTheFallbackSaysSo() = runBlocking {
        val tool = CreativeInsightNativeTool(ScriptedProvider("[{\"claim\":\"مختلق\",\"sources\":[\"S99\"],\"action\":\"جرّب\"}]"), FakeSearch())
        val out = JSONObject(tool.execute(JSONObject().put("goal", "زيادة المبيعات")))
        assertEquals("fallback", out.getString("status"))
        assertTrue(out.getString("message").isNotEmpty())
    }

    @Test fun threeAnglesAreSearched() = runBlocking {
        val search = FakeSearch()
        CreativeInsightNativeTool(ScriptedProvider("[]"), search).execute(JSONObject().put("goal", "زيادة المبيعات"))
        assertEquals(3, search.queries.size)
        assertEquals("subscription pricing", search.queries[2])
    }

    @Test fun anEmptySearchGivesAnHonestFallback() = runBlocking {
        val out = JSONObject(CreativeInsightNativeTool(ScriptedProvider("[]"), FakeSearch(failing = true))
            .execute(JSONObject().put("goal", "زيادة المبيعات")))
        assertEquals("fallback", out.getString("status"))
        assertTrue(out.getString("message").contains("تعذّر"))
    }

    @Test fun aTooShortGoalIsRefusedWithoutSearching() = runBlocking {
        val search = FakeSearch()
        val out = JSONObject(CreativeInsightNativeTool(ScriptedProvider("[]"), search).execute(JSONObject().put("goal", "a")))
        assertEquals("fallback", out.getString("status"))
        assertEquals(0, search.queries.size)
    }
}
