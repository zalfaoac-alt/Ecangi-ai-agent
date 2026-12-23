package org.ecangi.agent.iaaa.learning

import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate

/** The one format of the learning records, on disk and in the encrypted backup. */
object ExperienceCodec {
    private const val VERSION = 1
    private val ID = Regex("(?:retire:)?(?:weak|declined|time):[a-zA-Z0-9_]{1,80}")

    fun encode(s: ExperienceState): JSONObject {
        val days = JSONObject()
        s.days.toSortedMap().forEach { (day, d) -> days.put(day.toString(), encodeDay(d)) }
        val rulings = JSONObject()
        s.rulings.toSortedMap().forEach { (id, r) -> rulings.put(id, encodeRuling(r)) }
        return JSONObject().put("v", VERSION).put("days", days).put("rulings", rulings)
            .put("counted", JSONArray(s.counted.others.sorted())).put("counted_runs", encodeRuns(s.counted))
    }

    /** Each run of the app: the first and last number of every range, one after the other. */
    private fun encodeRuns(c: CountedIds) = JSONObject().apply {
        c.runs.toSortedMap().forEach { (run, ranges) ->
            put(run, JSONArray().apply { ranges.forEach { put(it.first).put(it.last) } })
        }
    }

    private fun decodeCounted(root: JSONObject): CountedIds {
        val others = root.optJSONArray("counted")?.let { a -> List(a.length()) { a.getString(it) } }
        val runs = if (root.has("counted_runs")) Strict.section(root, "counted_runs") else emptyList()
        require(runs.all { CountedIds.RUN.matches(it.first) }) { "invalid learning run" }
        return CountedIds(runs.associate { (run, v) -> run to Strict.ranges(v) }, others.orEmpty().toSet())
    }

    private fun encodeDay(d: LearningDay): JSONObject {
        val parts = JSONObject().apply { d.parts.toSortedMap().forEach { (p, n) -> put(p.name, n) } }
        val tools = JSONObject().apply {
            d.tools.toSortedMap().forEach { (tool, t) ->
                put(tool, JSONObject().put("worked", t.worked).put("failed", t.failed).put("declined", t.declined))
            }
        }
        return JSONObject().put("parts", parts).put("tools", tools)
    }

    private fun encodeRuling(r: OwnerRuling) =
        JSONObject().put("ruling", r.ruling.name).put("day", r.day.toString()).put("lesson", r.lesson)

    /** Strict: anything malformed throws IllegalArgumentException, so a bad backup is refused before any write. */
    fun decode(root: JSONObject): ExperienceState {
        require(root.opt("v") == VERSION) { "unsupported learning section" }
        val days = Strict.section(root, "days").associate { (k, v) -> Strict.date(k) to decodeDay(Strict.obj(v)) }
        val rulings = Strict.section(root, "rulings").map { (id, v) ->
            require(ID.matches(id)) { "invalid learning ruling id" }
            id to decodeRuling(Strict.obj(v))
        }.toMap()
        return ExperienceState(days, rulings, decodeCounted(root))
    }

    private fun decodeDay(o: JSONObject) = LearningDay(
        Strict.section(o, "parts").associate { (k, v) -> Strict.named<DayPart>(k) to Strict.count(v) },
        Strict.section(o, "tools").associate { (tool, v) ->
            require(ExperienceStore.validTool(tool)) { "invalid learning tool name" }
            val t = Strict.obj(v)
            fun count(name: String) = Strict.count(t.opt(name))
            tool to Tally(count("worked"), count("failed"), count("declined"))
        })

    private fun decodeRuling(o: JSONObject): OwnerRuling {
        val lesson = requireNotNull(o.opt("lesson") as? String) { "invalid learning lesson key" }
        return OwnerRuling(Strict.named(o.optString("ruling")), Strict.date(o.optString("day")), lesson)
    }

    private const val COUNT = "learning-count:"

    /** Pure: flat view for the restore check, one line per count of a day and per ruling. */
    fun rows(s: ExperienceState): Map<String, String> =
        s.days.entries.flatMap { (day, d) ->
            val tools = d.tools.flatMap { (tool, t) ->
                listOf("$tool:worked" to t.worked, "$tool:failed" to t.failed, "$tool:declined" to t.declined)
            }
            (d.parts.map { (part, n) -> part.name to n } + tools)
                .filter { it.second > 0 }.map { (name, n) -> "$COUNT$day:$name" to n.toString() }
        }.toMap() +
            s.rulings.entries.associate { (id, r) -> "learning-ruling:$id" to encodeRuling(r).toString() }

    /** What a restore leaves in one line: the higher count of a day, and for anything else what was [here] before. */
    fun joined(name: String, here: String, incoming: String): String =
        if (name.startsWith(COUNT)) maxOf(here.toInt(), incoming.toInt()).toString() else here
}

/** Strict readers: a value of the wrong kind is refused, never guessed. */
private object Strict {
    fun section(o: JSONObject, name: String): List<Pair<String, Any?>> =
        obj(o.opt(name)).let { s -> s.keys().asSequence().map { it to s.opt(it) }.toList() }

    fun obj(v: Any?): JSONObject = requireNotNull(v as? JSONObject) { "invalid learning record" }
    fun count(v: Any?): Int = requireNotNull((v as? Int)?.takeIf { it >= 0 }) { "invalid learning count" }
    fun ranges(v: Any?): List<IntRange> {
        val a = requireNotNull(v as? JSONArray) { "invalid learning ranges" }
        val ends = List(a.length()) { count(a.opt(it)) }
        require(ends.isNotEmpty() && ends.size % 2 == 0) { "invalid learning ranges" }
        val ranges = ends.chunked(2) { (from, to) -> from..to }
        require(ranges.none { it.isEmpty() || it.first == 0 }) { "invalid learning ranges" }
        return CountedIds.merged(ranges)
    }
    fun date(s: String): LocalDate =
        requireNotNull(runCatching { LocalDate.parse(s) }.getOrNull()) { "invalid learning day" }
    inline fun <reified T : Enum<T>> named(s: String): T =
        requireNotNull(enumValues<T>().firstOrNull { it.name == s }) { "invalid learning value" }
}
