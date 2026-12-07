package org.ecangi.agent.iaaa.cite

import org.ecangi.agent.iaaa.AnswerSourceFlow
import org.ecangi.agent.iaaa.SourceSupportChecker
import org.ecangi.agent.iaaa.ToolExecutionRecord
import org.json.JSONObject

/** Uses only current-turn page text when verifying an answer. */
internal object AnswerVerification {
    fun assemble(text: String, records: List<ToolExecutionRecord>,
                         sources: Map<String, String>, expectResearch: Boolean = false): ChatAnswerAssembler.Outcome {
        val toolsUsed = expectResearch || records.any {
            it.success && (it.name == "read_web_page" || it.name == "web_search")
        }
        val computed = records.filter { it.name == "arithmetic" && it.success }
            .mapNotNull { runCatching { JSONObject(it.output).get("result").toString() }.getOrNull() }
            .toSet()
        val checker = SourceSupportChecker()
        val quoteCheck = object : CitedAnswerVerifier.QuoteCheck {
            override fun reasonOrNull(sourceId: String, quote: String): String? {
                val r = checker.checkLiteralQuote(sourceId, quote, sources)
                return if (r.status == "SUPPORTED") null else (r.reason ?: "no_matching_quote")
            }
            override fun sourceFor(quote: String): String? =
                sources.keys.firstOrNull { reasonOrNull(it, expand(it, quote)) == null }

            override fun expand(sourceId: String, quote: String): String {
                if (checker.checkLiteralQuote(sourceId, quote, sources).reason != "quote_too_short") return quote
                val page = sources[sourceId] ?: return quote
                if (quote.isBlank()) return quote
                val candidates = page.lineSequence().filter { it.contains(quote) }.flatMap { line ->
                    sequenceOf(line) + Regex("""[^.!?。！？]+(?:[.!?。！？]+(?=\s|$)|$)""")
                        .findAll(line).map { it.value.trim() }
                }
                return candidates.firstOrNull { it.length <= 300 && it.contains(quote) &&
                    checker.checkLiteralQuote(sourceId, it, sources).status == "SUPPORTED" }
                    ?: QuoteWidening.widen(page, quote) {
                        checker.checkLiteralQuote(sourceId, it, sources).status == "SUPPORTED" } ?: quote
            }

            private val numbersByPage = mutableMapOf<String, Set<String>>()
            override fun pageNumbers(sourceId: String): Set<String> =
                numbersByPage.getOrPut(sourceId) { sources[sourceId]?.let { NumberTokens.extract(it) } ?: emptySet() }

            override fun pageText(sourceId: String): String = sources[sourceId].orEmpty()
        }
        return if (text == AnswerSourceFlow.RESPONSE_TRUNCATED_MARKER)
            ChatAnswerAssembler.Outcome.Legacy(text)
        else ChatAnswerAssembler.assemble(text, toolsUsed, quoteCheck, computed)
    }
}
