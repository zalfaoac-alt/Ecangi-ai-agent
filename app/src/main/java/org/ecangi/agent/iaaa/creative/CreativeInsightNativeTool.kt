package org.ecangi.agent.iaaa.creative

import kotlinx.coroutines.CancellationException
import org.ecangi.agent.iaaa.NativeTool
import org.ecangi.agent.iaaa.ToolDefinition
import org.ecangi.agent.iaaa.phone.PhoneIntents
import kotlin.coroutines.coroutineContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * The Insight Engine as one tool. The model decides when to call it (an open goal where non-obvious, evidence-backed
 * options help), exactly like think_deeply; there is no keyword list and no separate mode. It only reads public pages.
 */
class CreativeInsightNativeTool(
    private val engine: () -> InsightEngine,
    private val ownerContext: suspend (String) -> OwnerContext
) : NativeTool {
    override val definition = ToolDefinition(
        NAME,
        "Find unconventional but practical options for an open goal and test them against real web sources before proposing them. " +
            "Call it when the owner's goal is open-ended and conventional advice would not be enough (strategy, a stuck problem, " +
            "choosing between paths, finding a better way). Never call it for a simple or factual question: answer those directly. " +
            "Pass the owner's real goal in his own words, the relevant facts he stated in this chat as context, his language code, " +
            "and depth: quick for a fast sketch, deep when the stakes are high or he asked for thoroughness, otherwise auto. " +
            "Report the result as it is: status complete means three qualified ideas, partial means fewer, and say what was not verified.",
        JSONObject("""{"type":"object","properties":{
            "goal":{"type":"string"},"context":{"type":"string"},
            "language":{"type":"string","enum":["ar","en","fr"]},
            "depth":{"type":"string","enum":["auto","quick","deep"]}},"required":["goal"],"additionalProperties":false}""")
    )

    override suspend fun execute(arguments: JSONObject): String {
        val goal = arguments.optString("goal").trim()
        if (goal.length !in 2..1500) return error("INVALID_GOAL", "The goal is missing or too long.")
        val language = arguments.optString("language").takeIf { it in setOf("ar", "en", "fr") } ?: "en"
        val depth = when (arguments.optString("depth").lowercase()) { "quick" -> Depth.QUICK; "deep" -> Depth.DEEP; else -> Depth.AUTO }
        val said = arguments.optString("context").trim().take(1500)
        return try {
            val ownerGoal = coroutineContext[PhoneIntents.Owner]?.text?.trim()
                ?.take(MAX_OWNER_GOAL_LENGTH)?.takeIf { it.isNotBlank() }
            val base = ownerContext(ownerGoal.orEmpty())
            val ctx = if (said.isEmpty()) base else OwnerContext(base.facts + ContextFact("owner:said", said))
            val outcome = engine().run(InsightRequest(goal, language, ctx, depth, ownerGoal))
            coroutineContext[org.ecangi.agent.iaaa.cognitionruntime.CognitionTurn]?.recordInsights(outcome)
            json(outcome, language)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            error("INSIGHT_FAILED", "The insight analysis could not run now; answer without it and say so.")
        }
    }

    private fun error(code: String, message: String) =
        JSONObject().put("ok", false).put("status", "ERROR").put("code", code).put("message", message).toString()

    private fun json(o: InsightOutcome, lang: String): String {
        val items = JSONArray()
        o.items.forEach { i ->
            items.put(JSONObject().put("title", i.title).put("mechanism", i.mechanism).put("why_overlooked", i.whyOverlooked)
                .put("first_step", i.firstStep).put("biggest_risk", i.biggestRisk).put("prior_art", i.priorArt.name).put("kind", i.kind.name)
                .put("evidence", JSONArray(i.evidence.map { e ->
                    JSONObject().put("source_id", e.sourceId ?: JSONObject.NULL).put("context_ref", e.contextRef ?: JSONObject.NULL)
                        .put("url", e.url).put("stance", e.stance.name).put("quote", e.quote).put("verification", e.verification)
                })))
        }
        val sources = JSONArray(o.sources.map { JSONObject().put("id", it.sourceId).put("url", it.url).put("basis", it.basis.name) })
        return JSONObject().put("ok", o.status != Status.NONE).put("status", o.status.name).put("quick", o.quick)
            .put("items", items).put("sources", sources).put("limits", JSONArray(o.limits))
            .put("providers", JSONArray(o.providers.map { JSONObject().put("id", it.providerId).put("status", it.status).put("accepted", it.accepted) }))
            .put("summary", InsightRender.render(o, lang)).toString()
    }

    companion object {
        const val NAME = "creative_insight"
        private const val MAX_OWNER_GOAL_LENGTH = 1500
    }
}

/** Records the owner's own verdict on an idea. It only changes the order of future ideas, never what is true or allowed. */
class InsightFeedbackNativeTool(private val store: FeedbackStore) : NativeTool {
    override val definition = ToolDefinition(
        NAME,
        "Record the owner's verdict on an idea that creative_insight proposed, when he gives one (approves, rejects, rates it). " +
            "It only affects the order of future ideas. Never call it on your own guess of his opinion.",
        JSONObject("""{"type":"object","properties":{
            "title":{"type":"string"},"approved":{"type":"boolean"},
            "usefulness":{"type":"integer","minimum":1,"maximum":5},"feasibility":{"type":"integer","minimum":1,"maximum":5},
            "risk":{"type":"integer","minimum":1,"maximum":5}},"required":["title"],"additionalProperties":false}""")
    )

    override suspend fun execute(arguments: JSONObject): String {
        val title = arguments.optString("title").trim()
        if (title.isEmpty()) return JSONObject().put("ok", false).put("code", "INVALID_TITLE").toString()
        fun rating(k: String) = if (arguments.has(k)) arguments.optInt(k, 0).takeIf { it in 1..5 } else null
        val approved = if (arguments.has("approved")) arguments.optBoolean("approved") else null
        val usefulness = rating("usefulness"); val feasibility = rating("feasibility"); val risk = rating("risk")
        if (approved == null && usefulness == null && feasibility == null && risk == null)
            return JSONObject().put("ok", false).put("code", "NO_VERDICT").toString()
        return try {
            store.record(OwnerFeedback(Text.norm(title), "", approved, usefulness, feasibility, risk))
            JSONObject().put("ok", true).toString()
        } catch (e: CancellationException) { throw e } catch (_: Exception) {
            JSONObject().put("ok", false).put("code", "NOT_SAVED").toString()
        }
    }

    companion object { const val NAME = "insight_feedback" }
}
