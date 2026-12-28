package org.ecangi.agent.iaaa

/** Same-length numeric normalization for matching, never a translation of the owner's words. */
internal object NumericGlyphs {
    private fun digit(c: Char): Char = if (Character.isDigit(c)) '0' + Character.digit(c, 10) else c

    fun digits(text: String): String = buildString(text.length) { text.forEach { append(digit(it)) } }

    /** Arabic decimal/group and percent symbols are equivalent to their ASCII counterparts for recognition. */
    fun matching(text: String): String = buildString(text.length) {
        text.forEach { c -> append(when (c) {
            '\u066B' -> '.'
            '\u066C' -> ','
            '\u066A' -> '%'
            else -> digit(c)
        }) }
    }
}
