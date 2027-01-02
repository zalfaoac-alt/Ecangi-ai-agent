package org.ecangi.agent.iaaa.foresight

import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.sqrt
import org.ecangi.agent.iaaa.diag.Stamp
import org.json.JSONArray
import org.json.JSONObject

/**
 * What Eagle expects and how sure it is, written down before the day that decides it, so that it can be proved wrong.
 */
data class Forecast(
    val id: String, val question: String,
    /** What exactly has to be true on the day for the answer to be yes. */
    val yesWhen: String,
    /** The chance of yes, between 0 and 1, and when it was said. */
    val chance: Double, val said: Long,
    /** Epoch ms of the day that decides. */
    val due: Long,
    val reasonsFor: List<String> = emptyList(), val reasonsAgainst: List<String> = emptyList(),
    /** What would change its mind. */
    val wouldChange: String = "",
    /** The separate estimates behind [chance]. */
    val estimates: List<Double> = emptyList(),
    /** Earlier chances, oldest first: new facts change a forecast, they never rewrite what was said before. */
    val earlier: List<Said> = emptyList(),
    val end: End = End.OPEN, val settledAt: Long = 0, val proof: String = "",
    /** Looks at the result that brought no proof, and when to look again. */
    val misses: Int = 0, val lookAt: Long = due,
    /**
     * The day as it was named (a date is that whole day) and the place whose clock counts: a journey does not move it.
     */
    val day: String = "", val zone: String = "",
    /** Who showed how it ended: "owner", "source", or empty for one settled before this was kept. */ val shownBy: String = ""
) {
    enum class End { OPEN, YES, NO, UNCLEAR }
    data class Said(val at: Long, val chance: Double)

    /** When it is decided, in words; an older forecast knows only the instant. */
    val decides: String get() = decides(day, zone, due)

    val decided: Boolean get() = end == End.YES || end == End.NO

    /** Squared distance from what happened: 0 is perfect, a constant "fifty-fifty" always gives 0.25. */
    val miss: Double get() = off(chance)
    /** The same for what it said first, long before the day: the last word alone would flatter. */
    val firstMiss: Double get() = off(earlier.firstOrNull()?.chance ?: chance)
    private fun off(said: Double) = (said - if (end == End.YES) 1.0 else 0.0).let { it * it }

    fun revised(to: Double, from: List<Double>, now: Long): Forecast =
        copy(chance = to, said = now, estimates = from, earlier = earlier + Said(said, chance))

    fun settled(yes: Boolean, why: String, now: Long, by: String = SOURCE): Forecast =
        copy(end = if (yes) End.YES else End.NO, proof = why, settledAt = now, shownBy = by)

    /** A look that brought no proof: again a day later, and after a week of that he is asked. */
    fun unseen(now: Long): Forecast =
        if (misses + 1 < LOOKS) copy(misses = misses + 1, lookAt = now + DAY) else
            copy(misses = misses + 1, end = End.UNCLEAR, settledAt = now)

    companion object {
        const val DAY = 86_400_000L
        const val OWNER = "owner"
        const val SOURCE = "source"
        fun decides(day: String, zone: String, due: Long) = if (day.isEmpty()) Stamp.full(due) else
            day.replace('T', ' ') + " ($zone)"
        private const val LOOKS = 7
    }
}

/** How good the forecasts really were. Below [ENOUGH] decided ones the number would be luck, so none is claimed. */
internal data class ForecastScore(val decided: Int, val miss: Double, val bands: List<Band>,
                                  /** Nineteen times in twenty the true error lies this close to [miss]. */ val margin: Double = 0.0,
                                  /** The error of what was said first. */ val first: Double = 0.0,
                                  /**
                                   * What always naming the usual rate of these questions would score: to be better
                                   * than this is skill.
                                   */
                                  val usual: Double = 0.0) {
    data class Band(val from: Int, val to: Int, val count: Int, val saidPercent: Int, val happenedPercent: Int)
    val known: Boolean get() = decided >= ENOUGH

    companion object {
        const val ENOUGH = 20
        /** What always saying "fifty-fifty" would score. */
        const val COIN = 0.25
        private const val WIDTH = 20
        private const val SURE = 1.96
        private const val PERCENT = 100

        fun of(all: List<Forecast>): ForecastScore {
            val done = all.filter { it.decided }
            val bands = done.groupBy { ((it.chance * PERCENT).toInt() / WIDTH).coerceAtMost(PERCENT / WIDTH - 1) }
                .toSortedMap().map { (band, rows) ->
                Band(band * WIDTH, (band + 1) * WIDTH, rows.size, percent(rows.map { it.chance }.average()),
                    percent(rows.count { it.end == Forecast.End.YES }.toDouble() / rows.size))
            }
            if (done.isEmpty()) return ForecastScore(0, 0.0, bands)
            val miss = done.map { it.miss }.average()
            val spread = if (done.size < 2) 0.0 else sqrt(done.sumOf { (it.miss - miss) * (it.miss - miss) } / (
                done.size - 1))
            val rate = done.count { it.end == Forecast.End.YES }.toDouble() / done.size
            return ForecastScore(done.size, miss, bands, SURE * spread / sqrt(done.size.toDouble()),
                done.map { it.firstMiss }.average(), rate * (1 - rate))
        }

        fun percent(chance: Double): Int = Math.round(chance * PERCENT).toInt()
    }
}

/**
 * Several separate estimates in one: the mean of the odds' logarithms, so one timid estimate does not drown a sure
 * one.
 */
internal object Estimates {
    private const val LEAST = 0.01

    fun joined(all: List<Double>): Double {
        require(all.isNotEmpty())
        val mean = all.map { it.coerceIn(LEAST, 1 - LEAST) }.map { ln(it / (1 - it)) }.average()
        return 1 / (1 + exp(-mean))
    }
}

internal object ForecastCodec {
    fun encode(all: List<Forecast>): JSONArray = JSONArray(all.map(::one))

    private fun one(f: Forecast) = JSONObject().put("id", f.id).put("question", f.question).put("yesWhen", f.yesWhen)
        .put("chance", f.chance)
        .put("said", f.said).put("due", f.due).put("for", JSONArray(f.reasonsFor)).put(
            "against", JSONArray(f.reasonsAgainst))
        .put("wouldChange", f.wouldChange).put("estimates", JSONArray(f.estimates))
        .put("earlier", JSONArray(f.earlier.map { JSONObject().put("at", it.at).put("chance", it.chance) }))
        .put("end", f.end.name).put("settledAt", f.settledAt).put("proof", f.proof).put("misses", f.misses).put(
            "lookAt", f.lookAt)
        .put("day", f.day).put("zone", f.zone).put("shownBy", f.shownBy)

    /** Throws on anything malformed: a copy of his memory is checked whole before a line of it is written. */
    fun decode(rows: JSONArray): List<Forecast> = (0 until rows.length()).map { rows.getJSONObject(it) }.map { o ->
        Forecast(o.getString("id"), o.getString("question"), o.getString("yesWhen"), chance(o.getDouble("chance")),
            o.getLong("said"), o.getLong("due"),
            words(o.getJSONArray("for")), words(o.getJSONArray("against")), o.getString("wouldChange"),
            o.getJSONArray("estimates").let { a -> (0 until a.length()).map { chance(a.getDouble(it)) } },
            o.getJSONArray("earlier").let { a -> (0 until a.length()).map { a.getJSONObject(it) } }
                .map { Forecast.Said(it.getLong("at"), chance(it.getDouble("chance"))) },
            Forecast.End.valueOf(o.getString("end")), o.getLong("settledAt"), o.getString("proof"), o.getInt("misses"),
                o.getLong("lookAt"),
            o.optString("day"), o.optString("zone"), o.optString("shownBy"))
    }.also { all -> require(all.map { it.id }.toSet().size == all.size &&
        all.all { it.id.isNotBlank() && it.question.isNotBlank() }) { "invalid forecast" } }

    private fun chance(raw: Double) = raw.also { require(it in 0.0..1.0) { "invalid chance" } }
    private fun words(a: JSONArray) = (0 until a.length()).map { a.getString(it) }
}
