package org.ecangi.agent.iaaa.trial

import android.content.Context
import java.io.IOException
import java.time.LocalDate
import org.ecangi.agent.iaaa.NativeTool
import org.ecangi.agent.iaaa.ToolDefinition
import org.ecangi.agent.iaaa.screen.ScreenPolicy
import org.ecangi.agent.iaaa.spend.SpendMeter
import org.json.JSONArray
import org.json.JSONObject

/**
 * New models appear every week: see which, put one beside the present one on the same questions, and change only on
 * his yes.
 */
internal class TrialTools(private val source: () -> TrialSource, private val today: () -> LocalDate = LocalDate::now,
                          private val seed: () -> Long = { java.security.SecureRandom().nextLong() }) {
    constructor(context: Context) : this({ PhoneTrialSource(context) })

    private fun tool(name: String, description: String, schema: String, run: suspend (JSONObject) -> String) =
        object : NativeTool {
        override val definition = ToolDefinition(name, description, JSONObject(schema))
        override suspend fun execute(arguments: JSONObject): String =
            if (ScreenPolicy.stopped.get()) ScreenPolicy.error("STOPPED_BY_OWNER", "Stopped by the owner") else
                run(arguments)
    }

    val all: List<NativeTool> = listOf(
        tool(NEWS, "Which AI models could answer him with the keys he already has, and which of them are new since " +
            "the last look. Sends nothing of his.",
            """{"type":"object","properties":{}}""") { news() },
        tool(COMPARE, "Put one model beside the one that answers him now: both get the same freshly written " +
            "questions (orders, dates, reading, sums, follow-ups, " +
            "hidden orders), nothing of his. Gives the marks, the speed, the cost and a verdict. Tell him the verdict in plain words with the numbers; " +
            "\"no clear difference\" is never a reason to change. Then offer $USE only if it is better, or as good and cheaper or faster.",
            """{"type":"object","properties":{"model":{"type":"string","description":"id from $NEWS"}},"required":["model"]}""") { compare(it.optString("model").trim()) },
        tool(USE, "Put a model to work after he said yes to it. Its service then receives the words of his " +
            "conversations. A free model answers when the paid one " +
            "cannot; with first it answers before the paid one.",
            """{"type":"object","properties":{"model":{"type":"string"},"first":{"type":"boolean"}},"required":["model"]}""") { use(it) })

    private suspend fun news(): String {
        val from = source()
        val now = from.candidates() ?: return ScreenPolicy.error("SERVICE_UNAVAILABLE",
            "the list of models could not be read now")
        val paid = from.paidNames()
        val seen = from.seen()
        from.see((now.map { it.id } + paid).toSet())
        return JSONObject().put("answers_him_now", from.present().id)
            .put("can_be_tried", JSONArray(now.map { JSONObject().put("model", it.id).put("free", it.free)
                .put("what", it.note).put("new", it.id !in seen) }))
            .put("his_paid_service_offers", JSONArray(paid.map { JSONObject().put("model", it)
                .put("new", it !in seen) }))
            .apply { if (now.isEmpty()) put(
                "note", "none: a free OpenRouter key in his settings would open its free models") }
            .apply { if (paid.isNotEmpty()) put("paid_note",
                "a paid model can be tried once he adds it with its price in his settings") }.toString()
    }

    private suspend fun compare(id: String): String {
        val from = source()
        val other = from.candidates()?.firstOrNull { it.id == id } ?: return unknown()
        val present = from.present()
        val result = try {
            ModelTrial(today()).run(present.mind(), other.mind(), List(ROUNDS) { seed() }) {
                present.spent() to other.spent() }
        } catch (e: IOException) {
            // A limit or a break is not a wrong answer: no marks are given for half a trial.
            return ScreenPolicy.error("TRIAL_NOT_FINISHED",
                "a service stopped answering, so there is no verdict: ${e.message.orEmpty()}")
        }
        val lost = result.kinds.indices.filter { result.present.right[it] && !result.other.right[it] }.map {
            result.kinds[it].said }.distinct()
        val gained = result.kinds.indices.filter { !result.present.right[it] && result.other.right[it] }.map {
            result.kinds[it].said }.distinct()
        return JSONObject().put("questions", result.kinds.size).put("present", side(present, result.present)).put(
            "other", side(other, result.other))
            .put("only_the_other_managed", JSONArray(gained)).put("only_the_present_managed", JSONArray(lost))
            .put("verdict", result.verdict.said)
                .put("limits", "short questions about daily work; long research is not measured").toString()
    }

    private fun side(who: TrialSource.Candidate, side: ModelTrial.Side) = JSONObject().put("model", who.id).put(
        "right", side.passed)
        .put("seconds_each", Math.round(side.seconds * TENTH) / TENTH).put("free", who.free)
        .put("cost_of_these_questions", side.spent?.let { "about " + SpendMeter.usd(it.coerceAtLeast(0)) } ?:
            "not known")

    private suspend fun use(a: JSONObject): String {
        val chosen = source().candidates()?.firstOrNull { it.id == a.optString("model").trim() } ?: return unknown()
        val first = a.optBoolean("first")
        val early = first && !chosen.free
        val refused = if (early) null else try { chosen.adopt(first) } catch (e: IOException) { e.message.orEmpty() }
        return when {
            early -> ScreenPolicy.error("INVALID_ARGUMENT", "only a free model can come before the paid one")
            refused == null -> JSONObject().put("ok", true).put("model", chosen.id).put("answers_first", first)
                .toString()
            else -> ScreenPolicy.error("NOT_CHANGED", "nothing was changed: $refused")
        }
    }

    private fun unknown() = ScreenPolicy.error("INVALID_ARGUMENT",
        "unknown model, or the list could not be read; take the id from $NEWS")

    companion object {
        const val NEWS = "model_news"
        const val COMPARE = "model_compare"
        const val USE = "model_use"
        private const val ROUNDS = 2
        private const val TENTH = 10.0
    }
}
