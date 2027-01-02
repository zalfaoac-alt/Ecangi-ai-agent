package org.ecangi.agent.iaaa.watch

import org.json.JSONArray
import org.json.JSONObject

/** How a subject stands: in words, and as a number when it is one (a price, a rate). */
data class WatchState(val words: String, val value: Double? = null, val unit: String = "", val at: Long = 0) {
    /** Two numbers of one kind: then the numbers decide whether something changed, not an opinion about them. */
    fun sameKind(other: WatchState): Boolean = value != null && other.value != null &&
        unit.equals(other.unit, ignoreCase = true)
}

/** Something Eagle looks at again and again for him: a price, a date, a law, a post, a page, any subject. */
data class Watch(
    val id: String, val subject: String,
    /** In his words, what deserves a message; empty = any change. */
    val tellWhen: String = "",
    val everyMinutes: Int = DAY, val created: Long = 0,
    /** Epoch ms after which it ends by itself; 0 = until he says stop. */
    val until: Long = 0,
    val on: Boolean = true, val nextAt: Long = 0, val lookedAt: Long = 0,
    /** How it stood at the last look, and how it stood when he was last told: small steps never add up unseen. */
    val known: WatchState? = null, val told: WatchState? = null,
    /** Every different state since the first look, oldest first; of very many, the first and the latest. */
    val history: List<WatchState> = emptyList(),
    /** Looks in a row that brought no evidence. */
    val misses: Int = 0,
    /** Grows each time he changes or stops it: a look begun before that says nothing any more. */
    val turn: Int = 0,
    /** News that Android refused to show: said at the next look. */
    val owed: String = "",
    /** How often it really changed since the first look, also when the middle of [history] is no longer kept. */
    val changes: Int = 0
) {
    companion object {
        const val DAY = 24 * 60
        /** Android wakes no app more often than this. */
        const val SOONEST = 15
        private const val MINUTE = 60_000L
        private const val MISS_AGAIN = 60
        const val MISSES_TOLD = 3
        private const val HISTORY = 2000
    }

    /** What one look found. [evidence] stood word for word in what was read during this look. */
    data class Look(val state: WatchState, val changed: Boolean, val tell: Boolean, val news: String,
        val evidence: String)

    enum class Say { NOTHING, FIRST, CHANGE, CANNOT_SEE, ENDED }

    data class Step(val watch: Watch, val say: Say, val news: String = "")

    /** Android may wake Eagle late: what counts is his end, not when the look was planned. */
    fun finished(now: Long): Boolean = until > 0 && (now > until || nextAt > until)

    /** Pure: what this look changes and whether he hears of it. Null = it brought no evidence. */
    fun after(look: Look?, now: Long): Step = step(look, now).let {
        if (it.say == Say.NOTHING && owed.isNotEmpty()) Step(it.watch.copy(owed = ""), Say.CHANGE, owed)
        else if (it.say == Say.FIRST || it.say == Say.CHANGE) it.copy(watch = it.watch.copy(owed = "")) else it
    }

    private fun step(look: Look?, now: Long): Step {
        if (look == null) return missed(now)
        val state = look.state.copy(at = now)
        val seen = copy(misses = 0, nextAt = now + everyMinutes * MINUTE, lookedAt = now)
        return known?.let { compared(seen, it, state, look) }
            ?: Step(seen.copy(known = state, told = state, history = listOf(state)), Say.FIRST, look.news)
    }

    private fun missed(now: Long) = Step(
        copy(misses = misses + 1, nextAt = now + minOf(everyMinutes, MISS_AGAIN) * MINUTE, lookedAt = now),
        if (misses + 1 == MISSES_TOLD) Say.CANNOT_SEE else Say.NOTHING)

    private fun compared(seen: Watch, before: WatchState, state: WatchState, look: Look): Step {
        val changed = if (state.sameKind(before)) state.value != before.value else look.changed
        val different = told == null || !state.sameKind(told) || state.value != told.value
        // With a wish of his, the message follows the wish; without one, every real change is a message.
        val say = if (tellWhen.isBlank()) changed else look.tell && (changed || different)
        val kept = if (changed) seen.copy(known = state, changes = changes + 1, history = (history + state).let {
            all -> if (all.size <= HISTORY) all else all.take(1) + all.takeLast(HISTORY - 1) }) else seen
        return Step(if (say) kept.copy(told = state) else kept, if (say) Say.CHANGE else Say.NOTHING, look.news)
    }
}

internal object WatchCodec {
    fun encode(all: List<Watch>): String = JSONArray(all.map(::json)).toString()

    fun decode(raw: String): List<Watch> = JSONArray(raw).let {
        rows -> (0 until rows.length()).map { one(rows.getJSONObject(it)) } }

    private fun json(w: Watch) = JSONObject().put("id", w.id).put("subject", w.subject).put("tellWhen", w.tellWhen)
        .put("every", w.everyMinutes).put("created", w.created).put("until", w.until).put("on", w.on)
        .put("nextAt", w.nextAt).put("lookedAt", w.lookedAt).put("misses", w.misses).put("turn", w.turn).put(
            "owed", w.owed).put("changes", w.changes)
        .put("known", w.known?.let(::state) ?: JSONObject.NULL).put("told", w.told?.let(::state) ?: JSONObject.NULL)
        .put("history", JSONArray(w.history.map(::state)))

    fun state(s: WatchState): JSONObject = JSONObject().put("words", s.words).put("value", s.value ?: JSONObject.NULL)
        .put("unit", s.unit).put("at", s.at)

    private fun one(o: JSONObject) = Watch(o.getString("id"), o.getString("subject"), o.getString("tellWhen"),
        o.getInt("every"),
        o.getLong("created"), o.getLong("until"), o.getBoolean("on"), o.getLong("nextAt"), o.getLong("lookedAt"),
        o.optJSONObject("known")?.let(::state), o.optJSONObject("told")?.let(::state),
        o.getJSONArray("history").let { h -> (0 until h.length()).map { state(h.getJSONObject(it)) } },
            o.getInt("misses"), o.getInt("turn"),
        o.getString("owed"), o.optInt("changes", (o.getJSONArray("history").length() - 1).coerceAtLeast(0)))

    private fun state(o: JSONObject) = WatchState(o.getString("words"), if (o.isNull("value")) null else o.getDouble(
        "value"),
        o.getString("unit"), o.getLong("at"))
}
