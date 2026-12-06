package org.ecangi.agent.iaaa.cite

import java.text.Normalizer

/** Matches a complete extracted text block. It does not attest truth, authority, or entailment. */
internal object VerbatimPassageProof {
    private val layoutWhitespace = Regex("[ \t\n]+")
    private val paragraphBreak = Regex("\n[ \t]*\n(?:[ \t]*\n)*")
    private val markers = Regex("""\[[0-9]{1,2}]""")
    private val suffix = Regex("""(?:[ \t]+|(?<=[.!?؟。！？]))(?:\[[0-9]{1,2}][ \t]*)+([.!?؟。！？]?)$""")

    private fun layout(text: String) =
        Normalizer.normalize(text.replace("\r\n", "\n").replace('\r', '\n'), Normalizer.Form.NFC)

    private fun exact(text: String) = layoutWhitespace.replace(layout(text), " ").trim(' ')

    fun markedCitations(segment: String): List<Int> =
        markers.findAll(segment).map { it.value.substring(1, it.value.length - 1).toInt() }.distinct().toList()

    fun assertion(segment: String): String? {
        val trailing = suffix.find(segment.trimEnd()) ?: return null
        val prefix = segment.substring(0, trailing.range.first).trimEnd(' ', '\t')
        if (prefix.isBlank() || markers.containsMatchIn(prefix)) return null
        return prefix + trailing.groupValues[1]
    }

    fun blocks(page: String): Set<String> = layout(page).splitToSequence(paragraphBreak)
        .map(::exact).filter(String::isNotEmpty).toSet()

    fun matches(blocks: Set<String>, originalQuote: String, assertion: String): Boolean {
        val candidate = exact(assertion)
        return candidate.isNotEmpty() && candidate == exact(originalQuote) && candidate in blocks
    }
}
