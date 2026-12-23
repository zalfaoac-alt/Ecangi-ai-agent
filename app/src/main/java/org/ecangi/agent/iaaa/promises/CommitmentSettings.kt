package org.ecangi.agent.iaaa.promises

import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalTime

private const val HALF_AN_HOUR = 30L
private const val ONE_HOUR = 60L
private const val A_FEW_HOURS = 180L
private const val HALF_A_DAY = 720L
private const val A_DAY = 1440L
private const val MORNING = 9
private const val EVENING = 18

/** How often something happens. The owner picks it for the search and, separately, for his alerts. */
enum class CommitmentPace(val minutes: Long, val hours: List<Int> = emptyList()) {
    HALF_HOUR(HALF_AN_HOUR), HOUR(ONE_HOUR), THREE_HOURS(A_FEW_HOURS),
    TWICE_DAILY(HALF_A_DAY, listOf(MORNING, EVENING)), DAILY(A_DAY, listOf(MORNING));

    /** Is it time again? A fixed-hour pace is due once per hour mark, even when Android ran late. */
    fun due(last: Long, now: Long): Boolean = when {
        last <= 0 || last > now -> true
        hours.isEmpty() -> now - last >= minutes * MINUTE - SLACK
        else -> lastMark(now) > last
    }

    private fun lastMark(now: Long): Long {
        val local = Instant.ofEpochMilli(now).atZone(PromiseDueDate.beirut)
        val marks = listOf(local.toLocalDate(), local.toLocalDate().minusDays(1)).flatMap { day ->
            hours.map { day.atTime(LocalTime.of(it, 0)).atZone(PromiseDueDate.beirut).toInstant().toEpochMilli() }
        }
        return marks.filter { it <= now }.max()
    }

    private companion object {
        const val MINUTE = 60_000L
        // Android runs periodic work slightly early or late; two minutes early still counts as on time.
        const val SLACK = 120_000L
    }
}

enum class CommitmentSource { GMAIL, CHATS, WHATSAPP, FILES, CALENDAR }

/** Everything the owner decides about this engine. It can search only what is switched on here. */
internal data class CommitmentSettings(
    val on: Boolean = true,
    /** Files start with no folder: nothing on the phone is read until he picks one. */
    val sources: Set<CommitmentSource> = CommitmentSource.entries.toSet(),
    val allowedFolders: Set<String> = emptySet(),
    val blockedFolders: Set<String> = emptySet(),
    val search: CommitmentPace = CommitmentPace.HOUR,
    val alerts: CommitmentPace = CommitmentPace.TWICE_DAILY,
    val briefing: Boolean = true,
    val briefingHour: Int = 8,
    val daysBefore: Int = 1,
    val escalate: Boolean = true,
    /** Change a commitment alone only on strong proof; off = every change is a question to him. */
    val autoUpdate: Boolean = true,
    val drafts: Boolean = true,
    val learn: Boolean = true,
    val backfillDays: Int = 30
) {
    fun allows(source: CommitmentSource): Boolean = on && source in sources

    companion object {
        val BRIEFING_HOURS = 5..12
        val DAYS_BEFORE = 0..7
        val BACKFILL = listOf(7, 30, 90, 365)

        fun encode(value: CommitmentSettings): JSONObject = JSONObject().put("on", value.on)
            .put("sources", JSONArray().apply { value.sources.sorted().forEach { put(it.name) } })
            .put("allowed", texts(value.allowedFolders)).put("blocked", texts(value.blockedFolders))
            .put("search", value.search.name).put("alerts", value.alerts.name).put("briefing", value.briefing)
            .put("briefingHour", value.briefingHour).put("daysBefore", value.daysBefore)
            .put("escalate", value.escalate).put("autoUpdate", value.autoUpdate).put("drafts", value.drafts)
            .put("learn", value.learn).put("backfillDays", value.backfillDays)

        private fun texts(values: Set<String>) = JSONArray().apply { values.sorted().forEach { put(it) } }

        private fun strings(row: JSONObject, key: String): Set<String> =
            row.getJSONArray(key).let { list -> List(list.length()) { list.getString(it) } }.toSet()

        /** An unreadable value is an error: the caller then keeps the engine off instead of guessing his choice. */
        fun decode(row: JSONObject): CommitmentSettings = CommitmentSettings(
            on = row.getBoolean("on"),
            sources = strings(row, "sources").map(CommitmentSource::valueOf).toSet(),
            allowedFolders = strings(row, "allowed"), blockedFolders = strings(row, "blocked"),
            search = CommitmentPace.valueOf(row.getString("search")),
            alerts = CommitmentPace.valueOf(row.getString("alerts")),
            briefing = row.getBoolean("briefing"),
            briefingHour = row.getInt("briefingHour").coerceIn(BRIEFING_HOURS),
            daysBefore = row.getInt("daysBefore").coerceIn(DAYS_BEFORE),
            escalate = row.getBoolean("escalate"), autoUpdate = row.getBoolean("autoUpdate"),
            drafts = row.getBoolean("drafts"), learn = row.getBoolean("learn"),
            backfillDays = row.getInt("backfillDays").takeIf { it in BACKFILL } ?: BACKFILL.first())
    }
}
