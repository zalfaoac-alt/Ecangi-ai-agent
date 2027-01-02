package org.ecangi.agent.iaaa.cite

import org.ecangi.agent.iaaa.ToolExecutionRecord
import org.json.JSONObject

/**
 * SRC-05 and SRC-06 for the ordinary answer: does another page read in the same request give another figure in almost
 * the
 * same sentence? The figures are compared here; whether the two sentences are about the same thing is left to the
 * model,
 * which is asked to look again. A page of the same site, or one that repeats the text, is not a second opinion.
 */
internal object SourceDisagreement {
    data class Other(val claim: String, val quote: String, val sourceId: String, val sentence: String)

    private const val ALIKE = 0.7
    private const val LEAST_WORDS = 4
    private const val MOST = 4
    private const val LONGEST = 400

    /** The address of every page read in this request, by its sourceId. */
    fun addresses(records: List<ToolExecutionRecord>): Map<String, String> =
        records.filter { it.success && it.name == "read_web_page" }
        .mapNotNull { r -> runCatching { JSONObject(r.output) }.getOrNull()?.let {
            it.optString("sourceId") to it.optString("url") } }
        .filter { it.first.isNotBlank() && it.second.isNotBlank() }.toMap()

    private class Line(val text: String) {
        val words = SemanticSupport.words(text).filter { w -> w.none(Char::isDigit) }.toSet()
        private val numbers = NumberTokens.extract(text)
        val years = numbers.filter(NumberMatch::isYearToken).toSet()
        val figures = numbers - years
    }

    fun find(result: CitedAnswerVerifier.Result, pages: Map<String, String>, urls: Map<String, String>): List<Other> {
        if (result.mode != CitedAnswerVerifier.Mode.RESEARCH || pages.size < 2) return emptyList()
        val told = NumberTokens.extract(result.plainText)
        val lines = HashMap<String, List<Line>>()
        fun linesOf(id: String) = lines.getOrPut(id) {
            SentenceSplitter.split(pages.getValue(id)).filter { it.length <= LONGEST && it.any(Char::isDigit) }.map(
                ::Line)
                .filter { it.figures.isNotEmpty() && it.words.size >= LEAST_WORDS }
        }
        return quotes(result).flatMap { said ->
            val site = SourceGroups.site(urls[said.sourceId].orEmpty())
            pages.keys.filter { it != said.sourceId && SourceGroups.site(urls[it].orEmpty()) != site }.mapNotNull {
                id ->
                linesOf(id).firstOrNull { disagrees(said.line, it) && it.figures.none { f -> f in told } }
                    ?.let { Other(said.claim, said.line.text, id, it.text) }
            }
        }.distinctBy { it.sourceId to it.sentence }.take(MOST)
    }

    /** A quotation under a supported sentence of the answer, with a figure that the sentence repeats. */
    private class Said(val claim: String, val sourceId: String, val line: Line)

    private fun quotes(result: CitedAnswerVerifier.Result): List<Said> =
        result.segments.filter { it.status == CitedAnswerVerifier.Status.SUPPORTED }.flatMap { segment ->
            val stated = NumberTokens.extract(CitedAnswerVerifier.stripMarkers(segment.text))
            segment.markers.flatMap { result.bound[it].orEmpty() }
                .mapNotNull { c -> c.sourceId?.let { Said(segment.text, it, Line(c.quote.orEmpty())) } }
                .filter { said -> said.line.words.size >= LEAST_WORDS && said.line.figures.any { it in stated } }
        }

    /** Almost the same words, no figure in common, and no two different years that would explain it. */
    private fun disagrees(a: Line, b: Line): Boolean {
        val explained = a.years.isNotEmpty() && b.years.isNotEmpty() && a.years.none { it in b.years }
        return !explained && a.figures.none { it in b.figures } &&
            a.words.count { it in b.words } >= ALIKE * maxOf(a.words.size, b.words.size)
    }

    fun request(found: List<Other>): String? = if (found.isEmpty()) null else buildString {
        appendLine("Pages read in this request give different figures in almost the same sentence:")
        found.forEach { appendLine("- \"${it.quote}\" / sourceId ${it.sourceId}: \"${it.sentence}\"") }
        append("If they are about the same thing, give both figures, each with its own citation, its date and which " +
            "source is " +
            "the original one; never choose one silently. If they are about different things, keep your sentence as it is. " +
            "" + ChatPrompts.SAME_FORM)
    }
}
