package org.ecangi.agent.iaaa.promises

import java.text.Normalizer
import java.text.ParsePosition
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeFormatterBuilder
import java.time.format.DateTimeParseException
import java.time.format.ResolverStyle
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

    private val dateSpace = Regex("""[\p{Zs}\t]+""")
    private const val MONTH = """[\p{L}\p{M}]+"""
    private const val SPACE = """[\p{Zs}\t]+"""
    private const val DAY = """\p{Nd}{1,2}"""
    private const val YEAR = """\p{Nd}{4}"""
    private val dayFirst = token("""$DAY$SPACE$MONTH(?:$SPACE$MONTH)?$SPACE$YEAR""")
    private val monthFirst = token("""$MONTH$SPACE$DAY,$SPACE$YEAR""")
    private val numeric = token("""\p{Nd}{1,4}[/.-]\p{Nd}{1,2}[/.-]\p{Nd}{1,4}""")
    private val dayFirstFormats = listOf("en", "fr", "ar", "ar-LB").map { tag ->
        calendarFormat("d MMMM uuuu", Locale.forLanguageTag(tag))
    }
    private val monthFirstFormat = calendarFormat("MMMM d, uuuu", Locale.ENGLISH)

    fun verify(proposed: String?, evidence: String, sentAt: Instant?): LocalDate? {
        val expected = proposed?.takeIf { iso.matches(it) }?.let(::parse) ?: return null
        return resolve(evidence, sentAt)?.takeIf { it == expected }
    }

    // An absolute date is already part of the evidence identity. Relative dates need the source clock,
    // and a missing or mistaken model output must never change an identity for the same source.
    fun identityDate(evidence: String, sentAt: Instant?): LocalDate? =
        if (calendarDates(evidence).isEmpty()) relativeDate(evidence, sentAt) else null

    private fun resolve(evidence: String, sentAt: Instant?): LocalDate? {
        val words = marks.replace(evidence.lowercase(Locale.ROOT), "")
        val literalDates = calendarDates(evidence)
        return when {
            literalDates.isEmpty() -> relativeDate(evidence, sentAt)
            literalDates.size == 1 && !tomorrow.containsMatchIn(words) && !friday.containsMatchIn(words) ->
                literalDates.single()
            else -> null
        }
    }

    private fun relativeDate(evidence: String, sentAt: Instant?): LocalDate? {
        val words = marks.replace(evidence.lowercase(Locale.ROOT), "")
        val tomorrowHits = tomorrow.findAll(words).count()
        val fridayHits = friday.findAll(words).count()
        val sentDay = sentAt?.atZone(beirut)?.toLocalDate()
        return when {
            tomorrowHits + fridayHits != 1 -> null
            tomorrowHits == 1 -> sentDay?.plusDays(1)
            nextFriday.containsMatchIn(words) -> sentDay?.with(TemporalAdjusters.next(DayOfWeek.FRIDAY))
            else -> null
        }
    }

    // Invalid but recognizable dates still count as competing evidence. Slash and other numeric shapes
    // are not interpreted; only a standalone ASCII ISO literal can ground a numeric date.
    private fun calendarDates(evidence: String): List<LocalDate?> {
        val normalized = Normalizer.normalize(evidence, Normalizer.Form.NFC)
        val literals = isoToken.findAll(normalized).map { parse(it.value) }
        val named = namedDates(normalized, dayFirst, dayFirstFormats) +
            namedDates(normalized, monthFirst, listOf(monthFirstFormat))
        val ambiguous = numeric.findAll(normalized).filterNot { isoToken.matches(it.value) }.map { null }
        return (literals + named + ambiguous).toList()
    }

    private fun namedDates(
        evidence: String, pattern: Regex, formats: List<DateTimeFormatter>
    ): Sequence<LocalDate?> = pattern.findAll(evidence).mapNotNull { hit ->
        val value = dateSpace.replace(hit.value, " ")
            .map { it.digitToIntOrNull()?.digitToChar() ?: it }.joinToString("")
        formats.firstOrNull { fullParse(it, value) }?.let { value to it }
    }.map { (value, format) -> parse(value, format) }

    private fun fullParse(format: DateTimeFormatter, value: String): Boolean {
        val position = ParsePosition(0)
        format.parseUnresolved(value, position)
        return position.index == value.length && position.errorIndex < 0
    }

    private fun calendarFormat(pattern: String, locale: Locale): DateTimeFormatter =
        DateTimeFormatterBuilder().parseCaseInsensitive().appendPattern(pattern).toFormatter(locale)
            .withResolverStyle(ResolverStyle.STRICT)

    private fun parse(value: String, format: DateTimeFormatter = DateTimeFormatter.ISO_LOCAL_DATE): LocalDate? = try {
        LocalDate.parse(value, format)
    } catch (_: DateTimeParseException) {
        null
    }

    private fun token(grammar: String) = Regex("(?<![\\p{L}\\p{N}])(?:$grammar)(?![\\p{L}\\p{N}])")
}
