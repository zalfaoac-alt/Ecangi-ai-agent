package org.ecangi.agent.iaaa.cite

/**
 * LNG-04, LNG-06: inside an Arabic line the phone draws "+961 3 123 456" as "456 123 3 961+" and "-20%" as "20%-".
 * Each such number is wrapped in marks without width that keep it left to right; the characters stay the same.
 */
object NumberDirection {
    private const val START = '\u2066'
    private const val END = '\u2069'
    private const val EDGE = "[\\p{L}\\p{N}$START]"
    private const val PHONE = "(?:\\+|00?)\\d{1,4}(?:[ .-]?\\(?\\d{1,4}\\)?){1,6}"
    private const val LOCAL_PHONE = "\\d{2}[ -]\\d{3}[ -]?\\d{3}"
    private const val NOT_A_DATE = "(?!\\d{1,2}[-./]\\d{1,2}[-./]\\d{2,4})"
    private const val PERCENT = "[+\\-\u2212]\\d+(?:[.,]\\d+)* ?%"
    private const val SIGNED = "[+\\-\u2212][$€£]?\\d+(?:[.,]\\d+)*(?: ?[%$€£])?"
    private val NUMBERS = Regex("(?<!$EDGE)$NOT_A_DATE(?:$PERCENT|$PHONE|$LOCAL_PHONE|$SIGNED)(?![\\p{L}\\p{N}])")

    fun keep(text: String): String = NUMBERS.replace(text) { START + it.value + END }
}
