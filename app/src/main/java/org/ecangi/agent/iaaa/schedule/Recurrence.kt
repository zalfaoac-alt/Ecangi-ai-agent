package org.ecangi.agent.iaaa.schedule

import org.dmfs.rfc5545.DateTime
import org.dmfs.rfc5545.recur.Freq
import org.dmfs.rfc5545.recur.RecurrenceRule
import org.ecangi.agent.cleanv2.tr
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/**
 * Repeating reminders (NTF-05) in the calendar standard RFC 5545, reckoned by the open-source library lib-recur
 * (Apache 2.0) in the phone's local time: nine in the morning stays nine through a summer-time change or a journey.
 */
internal object Recurrence {
    private val allowed = setOf(Freq.HOURLY, Freq.DAILY, Freq.WEEKLY, Freq.MONTHLY, Freq.YEARLY)
    private val until = Regex("UNTIL=(\\d{8})(T\\d{6})?(Z)?")
    private val stamp = DateTimeFormatter.ofPattern("uuuuMMdd'T'HHmmss")
    private const val SHORTEST_MONTH = 28

    /** The rule as it is kept, or null when it is not one: every hour at most, its end in local time. */
    fun normal(text: String, zone: ZoneId = ZoneId.systemDefault()): String? = runCatching {
        val plain = text.trim().uppercase(java.util.Locale.ROOT).removePrefix("RRULE:").trimEnd(';')
        val local = until.replace(plain) { found ->
            val (day, time, utc) = found.destructured
            val at = LocalDateTime.parse(day + time.ifEmpty { "T235959" }, stamp)
            val here = if (utc.isEmpty()) at else at.toInstant(ZoneOffset.UTC).atZone(zone).toLocalDateTime()
            "UNTIL=" + here.format(stamp)
        }
        val components = local.split(';').associate { it.substringBefore('=') to it.substringAfter('=') }
        // At most one minute and second within each generated hour; BYHOUR may still select several hours.
        require(listOf("BYMINUTE", "BYSECOND").all { key -> components[key]?.split(',')?.distinct()?.size ?: 0 <= 1 })
        RecurrenceRule(local, RecurrenceRule.RfcMode.RFC5545_STRICT).takeIf { it.freq in allowed }?.let { local }
    }.getOrNull()

    /** The first occasion strictly after [after]; null when the rule has ended. */
    fun next(rule: String, first: LocalDateTime, after: LocalDateTime): LocalDateTime? {
        val occasions = RecurrenceRule(whole(rule, first), RecurrenceRule.RfcMode.RFC2445_LAX).iterator(date(first))
        // The library fast-forwards the original iterator, including its count limiter.
        if (after.isAfter(first)) occasions.fastForward(date(after))
        while (occasions.hasNext()) {
            val at = local(occasions.nextMillis())
            if (at.isAfter(after)) return at
        }
        return null
    }

    /** Is [first] itself an occasion of its rule? A rule for Mondays cannot begin on a Tuesday. */
    fun begins(rule: String, first: LocalDateTime): Boolean = next(rule, first, first.minusSeconds(1)) == first

    /** The 29th to the 31st fall on the last day of a shorter month instead of skipping it (RFC 7529). */
    private fun whole(rule: String, first: LocalDateTime): String {
        val days = Regex("BYMONTHDAY=([0-9,]+)").find(rule)?.groupValues?.get(1)
            ?.split(',')?.mapNotNull(String::toIntOrNull)
            ?: listOf(first.dayOfMonth).filter { "BYDAY" !in rule && "BYYEARDAY" !in rule && "BYWEEKNO" !in rule }
        val monthly = "FREQ=MONTHLY" in rule || "FREQ=YEARLY" in rule
        return if (monthly && days.any { it > SHORTEST_MONTH } && "SKIP=" !in rule)
            "RSCALE=GREGORIAN;$rule;SKIP=BACKWARD"
            else rule
    }

    private fun date(at: LocalDateTime) =
        DateTime(at.year, at.monthValue - 1, at.dayOfMonth, at.hour, at.minute, at.second)

    /** A floating time of the library is reckoned as if in UTC. */
    private fun local(millis: Long): LocalDateTime =
        Instant.ofEpochMilli(millis).atOffset(ZoneOffset.UTC).toLocalDateTime()

    /** The rule in his language, for a screen. */
    fun words(rule: String): String {
        val parts = rule.split(';').associate { it.substringBefore('=') to it.substringAfter('=', "") }
        val days = parts["BYDAY"].orEmpty().split(',').mapNotNull { day(it) }
        val every = parts["INTERVAL"]?.toIntOrNull() ?: 1
        val base = if (every == 1) single(parts["FREQ"]) else several(parts["FREQ"], every)
        val end = parts["UNTIL"]?.let { runCatching { LocalDateTime.parse(it, stamp).toLocalDate() }.getOrNull() }
        return listOfNotNull(base, days.takeIf { it.isNotEmpty() }?.joinToString("، ".takeIf { arabic() } ?: ", "),
            parts["COUNT"]?.let { tr("%s مرات", it) }, end?.let { tr("حتى %s", it) }).joinToString(" · ")
    }

    private fun arabic() = java.util.Locale.getDefault().language == "ar"

    private fun day(code: String): String? {
        val index = listOf("MO", "TU", "WE", "TH", "FR", "SA", "SU").indexOf(code.takeLast(2))
        return java.time.DayOfWeek.entries.getOrNull(index)
            ?.getDisplayName(java.time.format.TextStyle.FULL, java.util.Locale.getDefault())
    }
}

private fun single(unit: String?) = when (unit) {
    "HOURLY" -> tr("كل ساعة")
    "DAILY" -> tr("كل يوم")
    "WEEKLY" -> tr("كل أسبوع")
    "MONTHLY" -> tr("كل شهر")
    else -> tr("كل سنة")
}

private fun several(unit: String?, every: Int) = when (unit) {
    "HOURLY" -> tr("كل %s ساعات", every)
    "DAILY" -> tr("كل %s أيام", every)
    "WEEKLY" -> tr("كل %s أسابيع", every)
    "MONTHLY" -> tr("كل %s أشهر", every)
    else -> tr("كل %s سنوات", every)
}
