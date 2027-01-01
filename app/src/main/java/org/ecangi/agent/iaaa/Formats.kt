package org.ecangi.agent.iaaa

import java.time.format.DateTimeFormatter
import java.util.Locale
import org.ecangi.agent.iaaa.cite.LiteralSpans

/**
 * LNG-15: how the owner wants times, dates and numbers written. The start value is his rule of Dec 12 2026
 * ("11:05 PM", English month names); each choice then holds on every screen, in notices and in answers.
 */
object Formats {
    enum class Clock { TWELVE, TWENTY_FOUR }
    enum class Dates(val withYear: String?) { AS_IS(null), DAY_FIRST("dd/MM/uuuu"), YEAR_FIRST("uuuu-MM-dd"), MONTH_NAME("MMM d, uuuu") }
    enum class Numbers(val group: String, val decimal: String) { POINT(",", "."), COMMA(".", ","), SPACE("\u00A0", ",") }
    data class Style(val clock: Clock = Clock.TWELVE, val dates: Dates = Dates.AS_IS, val numbers: Numbers = Numbers.POINT)

    @Volatile var style = Style()

    private val DATE_WITH_YEAR = listOf("MMM d, uuuu", "dd MMM uuuu", "d/M/uuuu", "uuuu-MM-dd")
    private const val NOON = 12
    private const val TIME = "(?<![\\d:])(1[0-2]|0?[1-9]):([0-5]\\d)[ \u00A0]?([AaPp])[Mm]\\b"
    private const val NUMBER = "(?<![\\p{L}\\d.,:/])(?:\\d{1,3}(?:,\\d{3})+(?:\\.\\d+)?|\\d+\\.\\d+)(?![\\d:/]|[.,]\\d)"
    /** Where [NUMBER] stands among the groups of [PARTS]. */
    private const val NUMBER_GROUP = 4
    private val PARTS = Regex("$TIME|($NUMBER)")

    /** The same screen pattern with his clock and his order of the date. */
    fun pattern(own: String, chosen: Style = style): String {
        val date = DATE_WITH_YEAR.firstOrNull { it in own }
        val dated = if (date == null || chosen.dates.withYear == null) own else own.replace(date, chosen.dates.withYear)
        return if (chosen.clock == Clock.TWENTY_FOUR) dated.replace("h:mm a", "HH:mm") else dated
    }

    fun formatter(own: String, chosen: Style = style): DateTimeFormatter =
        DateTimeFormatter.ofPattern(pattern(own, chosen), Locale.ENGLISH)

    /** A full hour in the clock he chose. */
    fun hour(of: Int): String = java.time.LocalTime.of(of, 0).format(formatter("h:mm a"))

    /** An answer in his formats. Code, addresses and quoted lines keep every character. */
    fun show(text: String, chosen: Style = style): String {
        if (chosen.clock == Clock.TWELVE && chosen.numbers == Numbers.POINT) return text
        return LiteralSpans.prose(text) { part -> buildString {
            var at = 0
            PARTS.findAll(NumericGlyphs.matching(part)).forEach { found ->
                append(part, at, found.range.first)
                val original = part.substring(found.range)
                val (hour, minute, half) = found.destructured
                val number = found.groupValues[NUMBER_GROUP]
                append(when {
                    hour.isNotEmpty() && chosen.clock == Clock.TWENTY_FOUR ->
                        "%02d:%s".format(Locale.ROOT, hour.toInt() % NOON + if (half.lowercase() == "p") NOON else 0, minute)
                    number.isNotEmpty() -> original.mapIndexed { index, c -> when (number[index]) {
                        ',' -> chosen.numbers.group
                        '.' -> chosen.numbers.decimal
                        else -> c.toString()
                    } }.joinToString("")
                    else -> original
                })
                at = found.range.last + 1
            }
            append(part, at, part.length)
        } }
    }
}
