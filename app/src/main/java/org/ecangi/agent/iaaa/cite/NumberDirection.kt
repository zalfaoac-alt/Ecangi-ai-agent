package org.ecangi.agent.iaaa.cite

import org.ecangi.agent.iaaa.NumericGlyphs

/**
 * LNG-04, LNG-06, LNG-07, LNG-08: inside an Arabic line the phone draws "+961 3 123 456" as "456 123 3 961+",
 * "-20%" as "20%-", "$75.20" as "75.20$", and moves the last "/" of an address or the "PM" of a time to the other side.
 * Each such number is wrapped in marks without width that keep it left to right; the characters stay the same.
 */
object NumberDirection {
    private const val START = '\u2066'
    private const val END = '\u2069'
    private const val EDGE = "[\\p{L}\\p{N}$START]"
    private const val PHONE = "(?:\\+|00?)\\d{1,4}(?:[ .-]?\\(?\\d{1,4}\\)?){1,6}"
    private const val LOCAL_PHONE = "\\d{2}[ -]\\d{3}[ -]?\\d{3}"
    private const val NOT_A_DATE = "(?!\\d{1,2}[-./]\\d{1,2}[-./]\\d{2,4})"
    private const val AMOUNT = "\\d+(?:[.,]\\d+)*"
    private const val PERCENT = "[+\\-\u2212]?$AMOUNT(?:[-\u2013]$AMOUNT)? ?%"
    private const val MONEY = "[$€£] ?$AMOUNT|$AMOUNT ?[$€£]"
    private const val SIGNED = "[+\\-\u2212][$€£]?\\d+(?:[.,]\\d+)*(?: ?[%$€£])?"
    private const val WEB = "https?://[^\\s<>\"$START$END]*[^\\s<>\"$START$END.,;:!?)\\]،؛؟]"
    private const val MAIL = "(?<![._%+-])[A-Za-z0-9._%+-]+@[A-Za-z0-9-]+(?:\\.[A-Za-z0-9-]+)+"
    private const val TIME = "\\d{1,2}:\\d{2}(?::\\d{2})? ?[AaPp][Mm]"
    private val NUMBERS = Regex("(?<!$EDGE)(?:$WEB|$MAIL|$TIME)(?![\\p{L}\\p{N}])|" +
        "(?<!$EDGE)$NOT_A_DATE(?:$PERCENT|$PHONE|$LOCAL_PHONE|$SIGNED|$MONEY)(?![\\p{L}\\p{N}])")

    /** The text without the marks, for copying. */
    fun bare(text: String): String = text.filterNot { it == START || it == END }

    /** The same for a file: older office programs draw the marks above as boxes, but know this one. */
    fun inFile(text: String): String = wrap(text, LEFT_TO_RIGHT, LEFT_TO_RIGHT)

    const val LEFT_TO_RIGHT = "\u200E"

    fun keep(text: String): String = wrap(text, START.toString(), END.toString())

    private fun wrap(text: String, start: String, end: String): String = buildString {
        var at = 0
        NUMBERS.findAll(NumericGlyphs.matching(text)).forEach { match ->
            append(text, at, match.range.first)
            append(start).append(text, match.range.first, match.range.last + 1).append(end)
            at = match.range.last + 1
        }
        append(text, at, text.length)
    }
}
