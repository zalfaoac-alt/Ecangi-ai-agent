package org.ecangi.agent.iaaa.learning

import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest

/** How [CountedIds] is written in the learning records: "counted" and "counted_runs" as before, and "said". */
internal object CountedIdsCodec {
    private const val COUNTED = "counted"
    private const val RUNS = "counted_runs"
    private const val SAID = "said"
    /** day, part, [tool, outcome, tool, outcome...], then the numbers of the run or the names. */
    private const val ROW = 4

    fun encode(c: CountedIds, into: JSONObject) {
        into.put(COUNTED, JSONArray(c.others.sorted())).put(RUNS, runs(c)).put(SAID, said(c.what))
    }

    /** One short line that is the same only for the same names saying the same things; empty when there are none. */
    fun digest(c: CountedIds): String {
        if (c == CountedIds()) return ""
        val all = listOf(runs(c), JSONArray(c.others.sorted()), said(c.what)).flatMap(::flat).joinToString("\n")
        return MessageDigest.getInstance("SHA-256").digest(all.toByteArray()).joinToString("") { "%02x".format(it) }
    }

    private fun flat(v: Any): List<String> = if (v is JSONArray) listOf("$v")
        else Strict.pairs(v).sortedBy { it.first }.map { (k, x) -> "$k $x" }

    /** Each run of the app: the first and last number of every range, one after the other. */
    private fun runs(c: CountedIds) = JSONObject().apply { c.runs.forEach { (run, r) -> put(run, ends(r)) } }
    private fun ends(ranges: List<IntRange>) = JSONArray(ranges.flatMap { listOf(it.first, it.last) })

    /** Per run of the app ("" = names of another form) its rows, always in the same order. */
    private fun said(what: Map<CountedIds.Said, CountedIds>): JSONObject {
        val rows = what.flatMap { (said, ids) ->
            val names = ids.runs.mapValues { ends(it.value) } +
                mapOf("" to JSONArray(ids.others.sorted())).filterValues { it.length() > 0 }
            names.map { (run, which) -> run to row(said, which) }
        }
        return JSONObject().apply {
            rows.groupBy({ it.first }, { it.second })
                .forEach { (run, all) -> put(run, JSONArray(all.sortedBy { "$it" })) }
        }
    }

    private fun row(said: CountedIds.Said, which: JSONArray): JSONArray {
        val outcomes = said.outcomes.toSortedMap().flatMap { (tool, o) -> listOf(tool, o.name) }
        return JSONArray().put(said.day.toString()).put(said.part.name).put(JSONArray(outcomes)).put(which)
    }

    /** Strict, like the rest of the records. A record from before "said" has names only. */
    fun decode(root: JSONObject): CountedIds {
        val others = root.optJSONArray(COUNTED)?.let { a -> List(a.length()) { a.getString(it) } }
        val runs = if (root.has(RUNS)) Strict.section(root, RUNS) else emptyList()
        require(runs.all { CountedIds.RUN.matches(it.first) }) { "invalid learning run" }
        val rows = if (root.has(SAID)) Strict.section(root, SAID) else emptyList()
        val what = rows.flatMap { (run, all) -> Strict.list(all).map { decodeRow(run, Strict.list(it)) } }
            .groupBy({ it.first }, { it.second }).mapValues { CountedIds.union(it.value) }
        val all = CountedIds(runs.associate { (run, v) -> run to Strict.ranges(v) }, others.orEmpty().toSet(), what)
        require(all.consistent()) { "invalid learning names" }
        return all
    }

    private fun decodeRow(run: String, row: List<Any?>): Pair<CountedIds.Said, CountedIds> {
        require(row.size == ROW && (run.isEmpty() || CountedIds.RUN.matches(run))) { "invalid learning row" }
        val outcomes = Strict.list(row[2]).map(Strict::text).also { require(it.size % 2 == 0) { "invalid outcomes" } }
            .chunked(2).associate { (tool, end) -> tool to Strict.named<Outcome>(end) }
        require(outcomes.keys.all(ExperienceStore::validTool)) { "invalid learning tool name" }
        val said = CountedIds.Said(Strict.date(Strict.text(row[0])), Strict.named(Strict.text(row[1])), outcomes)
        val which = row.last()
        return said to if (run.isNotEmpty()) CountedIds(mapOf(run to Strict.ranges(which)))
            else CountedIds(others = Strict.list(which).map(Strict::text).toSet())
    }
}
