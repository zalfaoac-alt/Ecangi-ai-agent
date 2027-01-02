package org.ecangi.agent.iaaa.brief

import android.content.Context
import java.io.File
import java.time.LocalDate
import org.ecangi.agent.iaaa.NativeTool
import org.ecangi.agent.iaaa.ToolDefinition
import org.ecangi.agent.iaaa.UsageLedger
import org.ecangi.agent.iaaa.diag.Stamp
import org.ecangi.agent.iaaa.foresight.Forecast
import org.ecangi.agent.iaaa.foresight.ForecastScore
import org.ecangi.agent.iaaa.foresight.ForecastStore
import org.ecangi.agent.iaaa.library.ResearchLibrary
import org.ecangi.agent.iaaa.selfimprove.FailureLog
import org.ecangi.agent.iaaa.spend.SpendMeter
import org.json.JSONArray
import org.json.JSONObject

/**
 * What the phone itself recorded about Eagle's work in the last days: counted, never remembered or guessed by a model.
 */
internal class SelfReview(private val read: (days: Int) -> Records) : NativeTool {
    constructor(context: Context) : this({ records(context, it) })

    data class Records(val since: Long, val failures: List<FailureLog.Event>, val forecasts: List<Forecast>,
        val usage: UsageLedger.Day?,
                       val spentMicros: Map<String, Long>, val researches: Int)

    override val definition = ToolDefinition(
        NAME, "What the phone recorded about your own work in the last days: tools and services that failed, " +
        "answers that did not " +
        "hold, forecasts that came due and how accurate you are, use of the model and what was spent. Use it whenever he asks how well you work, what you " +
        "got wrong or what you cost, and for the weekly review. Speak of your mistakes plainly and never invent one or hide one.",
        JSONObject("""{"type":"object","properties":{"days":{"type":"integer","minimum":1}}}"""))

    override suspend fun execute(arguments: JSONObject): String {
        val days = arguments.optInt("days", WEEK).coerceAtLeast(1)
        val r = read(days)
        val wrong = r.failures.filter { it.time >= r.since }.groupBy {
            it.kind.name.lowercase(java.util.Locale.ROOT) + ": " + it.key }.entries
            .sortedByDescending { it.value.size }
        val due = r.forecasts.filter { it.decided && it.settledAt >= r.since }
        val score = ForecastScore.of(r.forecasts)
        return JSONObject().put("since", Stamp.full(r.since))
            .put("went_wrong", JSONArray(wrong.map { (what, all) -> JSONObject().put("what", what)
                .put("times", all.size).put("example", all.last().example) }))
            .put("forecasts_decided", JSONArray(due.map { JSONObject().put("question", it.question).put("said_percent",
                ForecastScore.percent(it.chance))
                .put("happened", it.end == Forecast.End.YES) }))
            .put("accuracy_over", "every forecast ever decided, not only these days")
            .put("accuracy", if (score.known) JSONObject().put("error", Math.round(score.miss * ROUND) / ROUND).put(
                "error_of_fifty_fifty", ForecastScore.COIN)
                else JSONObject().put("note", "not known yet: ${score.decided} of ${ForecastScore.ENOUGH} decided"))
            .put("model_requests", r.usage?.calls ?: JSONObject.NULL).put(
                "words_read_and_written_tokens", r.usage?.let { it.input + it.output } ?: JSONObject.NULL)
            .apply { if (r.usage?.partial == true) put("use_note",
                "some requests gave no count: the real use is higher") }
            .put("spent_this_month", JSONObject().also { o -> r.spentMicros.forEach { (who, micros) ->
                o.put(who, SpendMeter.usd(micros)) } })
            .put("spent_note", "since the first of the month; a service that is not named has no counted cost")
            .put("researches_kept", r.researches).toString()
    }

    companion object {
        const val NAME = "self_review"
        private const val WEEK = 7
        private const val ROUND = 1000.0

        private fun records(context: Context, days: Int): Records {
            val today = LocalDate.now()
            val first = today.minusDays(days - 1L)
            val since = first.atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
            val usage = UsageLedger(File(context.filesDir, "usage.json"))
            val used = (0 until days).mapNotNull { usage.day(first.plusDays(it.toLong())) }.reduceOrNull { a, b ->
                UsageLedger.Day(a.calls + b.calls, a.input + b.input, a.cached + b.cached, a.output + b.output,
                    a.partial || b.partial) }
            val meter = SpendMeter.Store(context)
            val spent = listOf(SpendMeter.DEEPSEEK, SpendMeter.COMPOSIO, SpendMeter.GEMINI, SpendMeter.BACKUP)
                .associateWith { meter.status(it).month }.filterValues { it > 0 }
            return Records(since, FailureLog(File(context.filesDir, "improvement_log.json")).all(),
                ForecastStore.of(context).all(), used, spent,
                ResearchLibrary.of(context).all().count { it.at >= since })
        }
    }
}
