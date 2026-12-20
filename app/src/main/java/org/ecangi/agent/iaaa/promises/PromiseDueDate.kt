package org.ecangi.agent.iaaa.promises

import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeParseException
import java.time.temporal.TemporalAdjusters
import java.util.Locale

/** A narrow calendar grammar, not evidence that an utterance is an actual promise. */
internal object PromiseDueDate {
    val beirut: ZoneId = ZoneId.of("Asia/Beirut")
    private val iso = Regex("[0-9]{4}-[0-9]{2}-[0-9]{2}")
    private val isoToken = Regex("(?<![\\p{L}\\p{N}-])${iso.pattern}(?![\\p{L}\\p{N}-])")
    private val marks = Regex("\\p{M}+")
    private val tomorrow = token("tomorrow|demain|غدا|بكرا|بكرة|bokra|bukra")
    private val friday = token("friday|vendredi|الجمعة")
    private val nextFriday = token("next friday|vendredi prochain|الجمعة الجاية|الجمعة المقبلة|الجمعة القادمة")

    fun verify(proposed: String?, evidence: String, sentAt: Instant?): LocalDate? {
        val expected = proposed?.takeIf { iso.matches(it) }?.let(::parse) ?: return null
        return resolve(evidence, sentAt)?.takeIf { it == expected }
    }

    // Explicit ISO dates are already part of the evidence identity. Relative dates need the source clock,
    // and a missing or mistaken model output must never change an identity for the same source.
    fun identityDate(evidence: String, sentAt: Instant?): LocalDate? =
        if (isoToken.containsMatchIn(evidence)) null else resolve(evidence, sentAt)

    private fun resolve(evidence: String, sentAt: Instant?): LocalDate? {
        val words = marks.replace(evidence.lowercase(Locale.ROOT), "")
        val literals = isoToken.findAll(words).map { it.value }.toList()
        val tomorrowHits = tomorrow.findAll(words).count()
        val fridayHits = friday.findAll(words).count()
        val relativeHits = tomorrowHits + fridayHits
        if (literals.size + relativeHits != 1) return null
        return if (literals.isNotEmpty()) parse(literals.single()) else {
            val sentDay = sentAt?.atZone(beirut)?.toLocalDate() ?: return null
            when {
                tomorrowHits == 1 -> sentDay.plusDays(1)
                fridayHits == 1 && nextFriday.containsMatchIn(words) ->
                    sentDay.with(TemporalAdjusters.next(DayOfWeek.FRIDAY))
                else -> null
            }
        }
    }

    private fun parse(value: String): LocalDate? = try {
        LocalDate.parse(value)
    } catch (_: DateTimeParseException) {
        null
    }

    private fun token(grammar: String) = Regex("(?<![\\p{L}\\p{N}])(?:$grammar)(?![\\p{L}\\p{N}])")
}
