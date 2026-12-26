package org.ecangi.agent.iaaa.cite

/** Owner's rule, 26 Dec 2026: Eagle always writes 0-9, also inside Arabic text. Quoted evidence is never touched. */
internal object WesternDigits {
    private const val ARABIC_ZERO = '\u0660'
    private const val PERSIAN_ZERO = '\u06f0'

    fun of(text: String): String {
        if (text.none { it in ARABIC || it in PERSIAN }) return text
        return buildString(text.length) {
            text.forEachIndexed { index, c ->
                append(when (c) {
                    in ARABIC -> '0' + (c - ARABIC_ZERO)
                    in PERSIAN -> '0' + (c - PERSIAN_ZERO)
                    // The Arabic decimal and thousands signs follow their digits; elsewhere they are left as written.
                    DECIMAL -> if (between(text, index)) '.' else c
                    THOUSANDS -> if (between(text, index)) ',' else c
                    else -> c
                })
            }
        }
    }

    private fun between(text: String, index: Int) =
        text.getOrNull(index - 1)?.isDigit() == true && text.getOrNull(index + 1)?.isDigit() == true

    private val ARABIC = ARABIC_ZERO..'\u0669'
    private val PERSIAN = PERSIAN_ZERO..'\u06f9'
    private const val DECIMAL = '\u066b'
    private const val THOUSANDS = '\u066c'
}
