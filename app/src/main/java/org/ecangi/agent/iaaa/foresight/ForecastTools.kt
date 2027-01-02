package org.ecangi.agent.iaaa.foresight

import android.content.Context
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import org.ecangi.agent.iaaa.LLMProvider
import org.ecangi.agent.iaaa.ModelProviderFactory
import org.ecangi.agent.iaaa.NativeTool
import org.ecangi.agent.iaaa.SourceSupportChecker
import org.ecangi.agent.iaaa.ToolDefinition
import org.ecangi.agent.iaaa.diag.Stamp
import org.ecangi.agent.iaaa.mind.OwnerRequest
import org.ecangi.agent.iaaa.screen.EnableService
import org.ecangi.agent.iaaa.screen.ScreenPolicy
import org.ecangi.agent.iaaa.watch.WatchLook
import org.json.JSONArray
import org.json.JSONObject

/** Making, listing and settling forecasts. Nothing here leaves the phone except the question to the mind itself. */
internal class ForecastTools(private val store: () -> ForecastStore, private val mind: () -> LLMProvider,
    private val plan: () -> Unit,
                             private val now: () -> Long = System::currentTimeMillis) {
    constructor(context: Context) : this({ ForecastStore.of(context) },
        { ModelProviderFactory.create(context, freeFirstChat = true) },
        { ForecastWorker.plan(context) })

    private fun tool(name: String, description: String, schema: String, run: suspend (JSONObject) -> JSONObject) =
        object : NativeTool {
        override val definition = ToolDefinition(name, description, JSONObject(schema))
        override suspend fun execute(arguments: JSONObject): String =
            if (ScreenPolicy.stopped.get()) ScreenPolicy.error("STOPPED_BY_OWNER", EnableService.STOPPED_NOTE) else
                run(arguments).toString()
    }

    private fun wrong(why: String) = JSONObject(ScreenPolicy.error("INVALID_ARGUMENT", why))

    val all: List<NativeTool> = listOf(
        tool(MAKE, "Say how likely something in the future is, for any subject and any span of time: a price, a " +
            "law, a deadline, a deal, whether a plan of his " +
            "will work. First gather the facts (web, his calendar, promises, projects), then call this: the same facts are weighed three separate times " +
            "from different sides and joined into one chance. It is written down with its day, and on that day Eagle looks up by itself what happened and " +
            "says whether it was right. Make the question decidable: yes_when states exactly what must be true on that day. For several possible " +
            "outcomes make one forecast for each. To change a forecast after new facts pass its id with the new facts only: its question, yes_when and day stay, " +
            "and another question is another forecast. In your reply give the chance, the strongest reason " +
            "on each side, and what would change your mind; never a bare number.",
            """{"type":"object","properties":{"question":{"type":"string"},"yes_when":{"type":"string"},"due":{"type":"string","description":"The date that decides it (that whole day), or a date and time: 2027-03-31 or 2027-03-31T17:00"},"zone":{"type":"string","description":"Only when the clock of another place counts, e.g. America/New_York; otherwise his phone's"},"facts":{"type":"string","description":"Everything found that bears on it, with dates and sources"},"reasons_for":{"type":"array","items":{"type":"string"}},"reasons_against":{"type":"array","items":{"type":"string"}},"would_change_my_mind":{"type":"string"},"id":{"type":"string"}},"required":["facts"]}""", ::make),
        tool(LIST, "The forecasts made for him: open ones, decided ones with what happened, and how accurate they " +
            "really were. Use it before you speak of your own accuracy.",
            """{"type":"object","properties":{}}""") { _ ->
            val all = store().all()
            JSONObject().put("forecasts", JSONArray(all.sortedByDescending { it.said }.map(::row))).put(
                "accuracy", score(ForecastScore.of(all)))
        },
        tool(SETTLE, "He said how a forecast ended, or a source read in this request shows it: write it down. Never " +
            "settle one on a guess: the words are looked up and read again.",
            """{"type":"object","properties":{"id":{"type":"string"},"happened":{"type":"boolean"},"proof":{"type":"string","description":"Copied word for word: the sentence in which he says it, or the passage of the source"}},"required":["id","happened","proof"]}""") { a ->
            val proof = a.optString("proof").trim()
            val yes = a.opt("happened") as? Boolean
            if (yes == null || proof.isEmpty()) return@tool wrong("happened and proof are needed")
            settle(store().get(a.optString("id")) ?: return@tool wrong("unknown id"), yes, proof)
        })

    /**
     * GPT G6-02: a sentence of the mind's own is no proof. The words must be his or a source's, and say this outcome.
     */
    private suspend fun settle(f: Forecast, yes: Boolean, proof: String): JSONObject {
        val request = kotlin.coroutines.coroutineContext[OwnerRequest]
        val own = request?.his(proof) == true
        val material = if (own) request?.said.orEmpty() else WatchLook.material(request?.read.orEmpty())
        val why = when {
            !own && f.decided -> "it is already decided; only his own word changes that"
            !own && material.none { SourceSupportChecker().textContainsQuote(it, proof) } ->
                "these words stand neither in what he wrote nor in what a tool returned in this request: read a " +
                    "source now and copy its passage, or ask him how it ended"
            ForecastMind.shown(mind(), f, material, proof, own)?.yes != yes ->
                "those words do not show this outcome, or they could not be checked now; the forecast stays as it " +
                    "is. Read a source that says it, or ask him to say how it ended"
            else -> null
        }
        val done = if (why != null) null else store().update(f.id) {
            it.settled(yes, proof, now(), if (own) Forecast.OWNER else Forecast.SOURCE) }
        if (done == null) return wrong(why ?: "unknown id")
        plan()
        return row(done).put("ok", true).put("accuracy", score(ForecastScore.of(store().all())))
    }

    private suspend fun make(a: JSONObject): JSONObject {
        val id = a.optString("id").trim()
        val old = if (id.isEmpty()) null else store().get(id)
        val question = a.optString("question").trim().ifEmpty { old?.question.orEmpty() }
        val yesWhen = a.optString("yes_when").trim().ifEmpty { old?.yesWhen.orEmpty() }
        val zone = a.optString("zone").trim().ifEmpty { old?.zone.orEmpty() }.ifEmpty { ZoneId.systemDefault().id }
        val named = if (a.has("due")) a.optString("due").trim() else old?.day.orEmpty()
        val due = if (a.has("due") || a.has("zone")) day(named, zone) else old?.due
        val why = when {
            id.isNotEmpty() && old == null -> "unknown id"
            old != null && old.end != Forecast.End.OPEN -> "this forecast is already decided; make a new one"
            question.isEmpty() || yesWhen.isEmpty() -> "question and yes_when are needed"
            old != null && (question != old.question || yesWhen != old.yesWhen || due != old.due) ->
                "a forecast keeps its question, yes_when and day, or its earlier " +
                "chances would be measured against something else; pass only its id and the new facts, or make a new forecast without id"
            due == null || due <= now() ->
                "due must be a future date, e.g. 2027-03-31, and zone a place such as Asia/Beirut"
            else -> null
        }
        if (why != null) return wrong(why)
        val seen = ForecastMind.estimates(mind(), ForecastMind.Asked(question, yesWhen,
            Forecast.decides(named, zone, checkNotNull(due)), a.optString("facts")), now())
        if (seen.isEmpty()) return JSONObject(ScreenPolicy.error("UNAVAILABLE",
            "No estimate came back from the model service. Say so; do not invent a chance."))
        val each = seen.map { it.chance }
        val chance = Estimates.joined(each)
        val kept = if (old == null) store().add { id -> Forecast(id, question, yesWhen, chance, now(), due,
            a.words("reasons_for"), a.words("reasons_against"),
            a.optString("would_change_my_mind").trim(), each, day = named, zone = zone) }
        else checkNotNull(store().update(old.id) { it.revised(chance, each, now()).copy(
            reasonsFor = a.words("reasons_for").ifEmpty { it.reasonsFor }, reasonsAgainst = a.words("reasons_against")
                .ifEmpty { it.reasonsAgainst },
            wouldChange = a.optString("would_change_my_mind").trim().ifEmpty { it.wouldChange }) })
        plan()
        return row(kept).put("ok", true).put("separate_views", JSONArray(seen.map {
            JSONObject().put("chance_percent", ForecastScore.percent(it.chance)).put("why", it.why) }))
            .apply { if (seen.size < ForecastMind.VIEWS) put("views_missing", "${ForecastMind.VIEWS - seen.size} of ${ForecastMind.VIEWS} views did not come back; " +
                "the chance rests on ${seen.size} only. Say so.") }
            .put("accuracy", score(ForecastScore.of(store().all())))
    }

    private fun row(f: Forecast) = JSONObject().put("id", f.id).put("question", f.question).put("yes_when", f.yesWhen)
        .put("chance_percent", ForecastScore.percent(f.chance)).put("said", Stamp.full(f.said)).put("due", f.decides)
        .put("reasons_for", JSONArray(f.reasonsFor)).put("reasons_against", JSONArray(f.reasonsAgainst)).put(
            "would_change_my_mind", f.wouldChange)
        .put("earlier", JSONArray(f.earlier.map { Stamp.full(it.at) + ": " + ForecastScore.percent(it.chance) + "%" }))
        .put("outcome", f.end.name.lowercase(java.util.Locale.ROOT)).put("proof", f.proof).put("shown_by", f.shownBy)

    private fun score(s: ForecastScore): JSONObject = JSONObject().put("decided", s.decided).apply {
        if (!s.known) put("note",
            "Fewer than ${ForecastScore.ENOUGH} are decided: the true accuracy is not known yet. Say so if it matters.")
        else put("error", short(s.miss)).put("give_or_take", short(s.margin)).put(
            "error_of_the_first_word", short(s.first))
            .put("error_of_fifty_fifty", ForecastScore.COIN).put(
                "error_of_always_saying_how_often_it_happens", short(s.usual)).put("lower_is_better", true)
            .put("when_it_said", JSONArray(
                s.bands.map { "${it.saidPercent}% (${it.count}): happened ${it.happenedPercent}%" }))
    }

    private fun short(v: Double) = Math.round(v * ROUND) / ROUND

    /** A date alone is decided when that day is over there. */
    private fun day(text: String, zone: String): Long? = runCatching { runCatching { LocalDateTime.parse(text) }
        .recoverCatching { LocalDate.parse(text).plusDays(1).atStartOfDay() }.getOrThrow().atZone(ZoneId.of(zone))
            .toInstant().toEpochMilli() }.getOrNull()

    companion object {
        const val MAKE = "forecast_make"
        const val LIST = "forecast_list"
        const val SETTLE = "forecast_settle"
        private const val ROUND = 1000.0
    }
}

private fun JSONObject.words(key: String): List<String> = optJSONArray(key)
    ?.let { r -> (0 until r.length()).map { r.optString(it).trim() }.filter(String::isNotEmpty) }.orEmpty()
