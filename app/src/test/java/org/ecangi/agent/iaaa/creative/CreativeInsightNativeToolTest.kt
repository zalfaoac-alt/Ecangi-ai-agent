package org.ecangi.agent.iaaa.creative

import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.LLMProvider
import org.ecangi.agent.iaaa.ModelTurn
import org.ecangi.agent.iaaa.NativeTool
import org.ecangi.agent.iaaa.NativeToolCall
import org.ecangi.agent.iaaa.ToolDefinition
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CreativeInsightNativeToolTest {
    private class DirectReasoner() : InsightReasoner {
        override suspend fun assessIntent(request: InsightRequest): Intent = Intent(Route.DIRECT)
        override suspend fun understandGoal(request: InsightRequest) = GoalDraft()
        override suspend fun conventionalMechanisms(goal: GoalModel) = emptyList<String>()
        override suspend fun cluster(texts: List<String>) = emptyList<List<Int>>()
        override suspend fun judgeEvidence(candidate: Candidate, doc: Retrieved) = error("unused")
        override suspend fun assessFeasibility(goal: GoalModel, candidate: Candidate, docs: List<Retrieved>) =
            error("unused")
    }
    private val noWeb = object : WebResearch {
        override suspend fun search(query: String): List<SearchHit>? = null
        override suspend fun read(url: String): PageText? = null
    }
    private fun tool(seen: MutableList<InsightRequest>? = null) = CreativeInsightNativeTool(
        { InsightEngine(object : InsightReasoner by DirectReasoner() {
            override suspend fun assessIntent(request: InsightRequest): Intent { seen?.add(request);
                return DirectReasoner().assessIntent(request) }
        }, emptyList(), noWeb) },
        { OwnerContext(listOf(ContextFact("mem:1", "fact"))) })

    @Test fun aDirectQuestionIsReportedAsDirectWithoutAnalysis() = runBlocking {
        val out = JSONObject(tool().execute(JSONObject().put("goal", "What is the capital of France?")))
        assertEquals("DIRECT", out.getString("status"))
        assertEquals(0, out.getJSONArray("items").length())
    }

    @Test fun anInvalidGoalIsRefusedAndAnEngineFailureIsReportedNotHidden() = runBlocking {
        assertEquals("INVALID_GOAL", JSONObject(tool().execute(JSONObject().put("goal", " "))).getString("code"))
        val broken = CreativeInsightNativeTool({ error("no engine") }, { OwnerContext() })
        val failed = JSONObject(broken.execute(JSONObject().put("goal", "grow my shop")))
        assertFalse(failed.getBoolean("ok"))
        assertEquals("INSIGHT_FAILED", failed.getString("code"))
    }

    @Test fun languageDepthAndContextReachTheEngine() = runBlocking {
        val seen = mutableListOf<InsightRequest>()
        tool(seen = seen).execute(JSONObject().put("goal", "grow my shop").put("language", "fr").put("depth",
            "deep").put("context", "I sell bread"))
        val r = seen.single()
        assertEquals("fr", r.language)
        assertEquals(Depth.DEEP, r.depth)
        assertEquals(listOf("mem:1", "owner:said"), r.context.facts.map { it.ref })
    }

    @Test fun feedbackToolNeedsARealVerdictAndRecordsOnlyOrderingData() = runBlocking {
        val store = InMemoryFeedbackStore()
        val t = InsightFeedbackNativeTool(store)
        assertEquals("NO_VERDICT", JSONObject(t.execute(JSONObject().put("title", "Idea"))).getString("code"))
        assertEquals("NO_VERDICT",
            JSONObject(t.execute(JSONObject().put("title", "Idea").put("usefulness", 9))).getString("code"))
        assertTrue(JSONObject(t.execute(JSONObject().put("title", "Idea One").put("approved", true).put("usefulness",
            5))).getBoolean("ok"))
        assertTrue(store.weight(Text.norm("Idea One"), "") > 0.0)
        assertEquals(0.0, store.weight("other", ""), 0.0)
    }

    @Test fun plainTextIsNullForToolCallsAndCutOffReplies() {
        assertEquals("x", ModelTurn("  x ").plainTextOrNull())
        assertNull(ModelTurn("{\"a\":", finishReason = "length").plainTextOrNull())
        assertNull(ModelTurn("x", listOf(NativeToolCall("1", "web_search", "{}"))).plainTextOrNull())
    }

    @Test fun webAdapterMapsToolOutputAndFailures() = runBlocking {
        val search = object : NativeTool {
            override val definition = ToolDefinition("web_search", "", JSONObject())
            override suspend fun execute(arguments: JSONObject) = """{"results":[{"title":"T","url":"https://a.example","snippet":"s"}]}"""
        }
        val read = object : NativeTool {
            override val definition = ToolDefinition("read_web_page", "", JSONObject())
            override suspend fun execute(arguments: JSONObject) = """{"success":false,"error":"blocked"}"""
        }
        val web = ToolWebResearch(search, read)
        assertEquals("https://a.example", web.search("q")!!.single().url)
        assertNull(web.read("https://a.example"))
    }
}
