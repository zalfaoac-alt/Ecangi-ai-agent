package org.ecangi.agent.cleanv2

import android.text.SpannableString
import android.text.Spanned
import android.text.style.TtsSpan
import java.time.LocalDate
import java.time.format.DateTimeParseException

/** Optional Android speech hints preserve the original characters and leave regional readings to the voice. */
internal object VoicePronunciation {
    data class DateHint(val range: IntRange, val date: LocalDate)

    private val date = Regex("(?<![\\p{L}\\p{N}-])[0-9]{4}-[0-9]{2}-[0-9]{2}(?![\\p{L}\\p{N}-])")

    fun dates(text: String): List<DateHint> = date.findAll(text).mapNotNull { match ->
        val day = try { LocalDate.parse(match.value) } catch (_: DateTimeParseException) { return@mapNotNull null }
        DateHint(match.range, day)
    }.toList()

    fun apply(text: String): CharSequence {
        val dates = dates(text)
        if (dates.isEmpty()) return text
        return SpannableString(text).apply {
            for ((range, date) in dates) {
                val span = TtsSpan.DateBuilder().setYear(date.year).setMonth(date.monthValue - 1)
                    .setDay(date.dayOfMonth).build()
                setSpan(span, range.first, range.last + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
        }
    }
}
