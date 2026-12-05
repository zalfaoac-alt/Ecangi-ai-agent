package org.ecangi.agent.iaaa.creative

import kotlinx.coroutines.CancellationException
import org.ecangi.agent.iaaa.LLMProvider
import org.ecangi.agent.iaaa.NativeTool
import org.ecangi.agent.iaaa.ToolDefinition
import org.json.JSONArray
import org.json.JSONObject

/** Exposes the creative insight pipeline to the agent. Search goes through the same web_search tool as everything else. */
class CreativeInsightNativeTool(
    private val provider: LLMProvider,
    private val search: NativeTool
) : NativeTool {
    override val definition = ToolDefinition(
        "creative_insight",
        "Find non-obvious, source-backed angles on a goal: tests conventional assumptions with three searches " +
            "and returns only insights that cite the sources found. Use when the owner asks for new ideas or a fresh view.",
        JSONObject("""{"type":"object","properties":{"goal":{"type":"string"},"context":{"type":"string"}},"required":["goal"],"additionalProperties":false}""")
    )

    override suspend fun execute(arguments: JSONObject): String {
        val goal = arguments.optString("goal").trim()
        val context = arguments.optString("context").trim().take(800)
        if (goal.length !in 2..500) return output("fallback", message = "الهدف غير واضح، أحتاج جملة أوضح.")
        val ids = mutableMapOf<String, String>()
        val pipeline = CreativeInsightPipeline(ModelInsightReasoner(provider))
        val result = try {
            pipeline.run(goal, context, { q ->
                val raw = search.execute(JSONObject().put("query", q))
                InsightParsing.findings(raw) { url -> ids.getOrPut(url) { "S${ids.size + 1}" } }
            })
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return output("fallback", message = "تعذّر إكمال البحث الإبداعي الآن.")
        }
        return when (result) {
            is PipelineResult.Insights -> output("insights", insights = result.items, urls = ids)
            is PipelineResult.Fallback -> output("fallback", message = result.message)
        }
    }

    private fun output(status: String, insights: List<Insight> = emptyList(), message: String = "",
                       urls: Map<String, String> = emptyMap()): String {
        val arr = JSONArray()
        insights.forEach { arr.put(JSONObject().put("claim", it.claim).put("sources", JSONArray(it.sourceIds)).put("action", it.action)) }
        val srcs = JSONObject()
        urls.forEach { (url, id) -> srcs.put(id, url) }
        return JSONObject().put("status", status).put("insights", arr).put("sources", srcs).put("message", message).toString()
    }
}
