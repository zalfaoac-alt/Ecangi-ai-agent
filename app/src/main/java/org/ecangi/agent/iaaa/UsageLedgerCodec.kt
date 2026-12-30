package org.ecangi.agent.iaaa

import java.time.LocalDate
import org.ecangi.agent.iaaa.UsageLedger.Day
import org.ecangi.agent.iaaa.UsageLedger.Measured
import org.ecangi.agent.iaaa.UsageLedger.Companion.HISTORY_INCOMPLETE
import org.ecangi.agent.iaaa.deepmemory.SecureJson
import org.json.JSONArray
import org.json.JSONObject

/** Pure usage representation and projections. All reads, locks and atomic writes stay in UsageLedger. */
internal object UsageLedgerCodec {
    fun nonnegative(value: Any?): Long? = when (value) {
        is Int -> value.toLong().takeIf { it >= 0 }
        is Long -> value.takeIf { it >= 0 }
        else -> null
    }

    /** In-flight identities are local write-ahead evidence, not measured calls or tokens. */
    data class Entry(val day: Day, val pending: Set<String> = emptySet(), val provisional: Boolean = false) {
        fun measured(): Day = day.copy(partial = day.partial || pending.isNotEmpty())
    }

    fun row(d: Day): JSONObject = JSONObject().put("calls", d.calls).put("input", d.input)
        .put("cached", d.cached).put("output", d.output).apply { if (d.partial) put("partial", true) }

    fun row(entry: Entry): JSONObject = row(entry.day).apply {
        if (entry.pending.isNotEmpty()) put("pending", JSONArray(entry.pending.toList()))
        if (entry.provisional) put("provisional", true)
    }

    fun entry(row: JSONObject): Entry? {
        val calls = nonnegative(row.opt("calls")) ?: return null
        val input = nonnegative(row.opt("input")) ?: return null
        val cached = nonnegative(row.opt("cached")) ?: return null
        val output = nonnegative(row.opt("output")) ?: return null
        val partial = if (row.has("partial")) row.opt("partial") as? Boolean ?: return null else false
        val pending = linkedSetOf<String>()
        if (row.has("pending")) {
            val ids = row.optJSONArray("pending") ?: return null
            for (i in 0 until ids.length()) {
                val id = ids.opt(i) as? String ?: return null
                if (id.isBlank() || !pending.add(id)) return null
            }
        }
        val provisional = if (row.has("provisional")) row.opt("provisional") as? Boolean ?: return null else false
        val day = Day(calls, input, cached, output, partial)
        if (provisional && (day != Day(0, 0, 0, 0) || pending.isEmpty())) return null
        return Entry(day, pending, provisional)
    }

    fun numbers(row: JSONObject): Day? = entry(row)?.measured()

    fun previous(all: JSONObject, day: LocalDate): Entry =
        if (!all.has(day.toString())) Entry(Day(0, 0, 0, 0))
        else all.optJSONObject(day.toString())?.let(::entry)
            ?: throw org.ecangi.agent.iaaa.deepmemory.SecureJson.Damaged("invalid usage counts")

    fun sum(a: Day, b: Day): Day = Day(Math.addExact(a.calls, b.calls),
        Math.addExact(a.input, b.input), Math.addExact(a.cached, b.cached), Math.addExact(a.output, b.output),
        a.partial || b.partial || a.cached > a.input || (b.cached > b.input && a.input > a.cached))

    fun historyIncomplete(all: JSONObject): Boolean {
        if (!all.has(HISTORY_INCOMPLETE)) return false
        if (all.opt(HISTORY_INCOMPLETE) != true) throw SecureJson.Damaged("invalid usage recovery marker")
        return true
    }

    data class MeasurementSnapshot(val data: JSONObject?, val previous: Boolean = false)

    fun measure(snapshot: MeasurementSnapshot, day: LocalDate, zone: java.time.ZoneId, resetSince: (Long) -> Boolean): Measured {
        val all = snapshot.data
        if (all == null) return Measured(null, false, "usage ledger unavailable or set aside")
        val since = day.atStartOfDay(zone).toInstant().toEpochMilli()
        val parsed = all.optJSONObject(day.toString())?.let(::numbers)
        return if (snapshot.previous || runCatching { historyIncomplete(all) }.getOrDefault(true))
            Measured(parsed, false, "usage ledger recovered from an older generation; count is partial")
        else if (resetSince(since)) Measured(parsed, false, "usage ledger was reset today; today's count is partial")
        else if (all.has(day.toString()) && (parsed == null || parsed.partial || parsed.cached > parsed.input))
            Measured(parsed, false, "usage counts incomplete or invalid")
        else Measured(parsed, true)
    }

    fun monthFrom(snapshot: MeasurementSnapshot, day: LocalDate, zone: java.time.ZoneId, resetSince: (Long) -> Boolean): Day {
        val all = snapshot.data
        if (all == null) return Day(0, 0, 0, 0, partial = true)
        val since = day.withDayOfMonth(1).atStartOfDay(zone).toInstant().toEpochMilli()
        var total = Day(0, 0, 0, 0, partial = snapshot.previous || resetSince(since) ||
            runCatching { historyIncomplete(all) }.getOrDefault(true))
        all.keys().asSequence().filter { it.startsWith(day.toString().take(7)) }.forEach { key ->
            val count = all.optJSONObject(key)?.let(::numbers)
            total = if (count == null) total.copy(partial = true)
                else runCatching { sum(total, count.copy(partial = count.partial || count.cached > count.input)) }
                    .getOrElse { total.copy(partial = true) }
        }
        return total
    }
}
