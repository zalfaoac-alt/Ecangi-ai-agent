package org.ecangi.agent.cleanv2

/**
 * Makes text that came from an outside model or server safe to show beside Eagle's own words: it cannot look like one
 * of Eagle's citation markers, cannot flip the reading direction of what follows, and is set apart line by line.
 */
internal object ReceiptText {
    private const val FSI = '\u2068'
    private const val PDI = '\u2069'
    private val CONTROLS = Regex(
        "[\\u200E\\u200F\\u202A-\\u202E\\u2066-\\u2069\\u0000-\\u0008\\u000B\\u000C\\u000E-\\u001F\\u007F]")

    fun safe(text: String, limit: Int): String {
        val cut = text.take(limit).let { if (it.isNotEmpty() && it.last().isHighSurrogate()) it.dropLast(1) else it }
        val clean = cut.replace(CONTROLS, "").replace('[', '\uFF3B').replace(']', '\uFF3D')
            .replace('`', '\u02CB').replace('*', '\u2217').replace('<', '\u2039').replace('>', '\u203A')
        return clean.lines().joinToString("\n") { "$FSI│ $it$PDI" }
    }
}
