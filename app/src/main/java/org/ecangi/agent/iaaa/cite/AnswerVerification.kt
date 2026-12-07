package org.ecangi.agent.iaaa.cite

import org.ecangi.agent.iaaa.AnswerSourceFlow
import org.ecangi.agent.iaaa.SourceSupportChecker
import org.ecangi.agent.iaaa.ToolExecutionRecord
import org.json.JSONObject

/** Uses only current-turn page text when verifying an answer. */
internal object AnswerVerification {
    private val YEAR = Regex("(?<!\\d)(?:18|19|20)\\d{2}(?!\\d)")

    fun assemble(text: String, records: List<ToolExecutionRecord>,
                         sources: Map<String, String>, expectResearch: Boolean = false,
                         turn: String? = null): ChatAnswerAssembler.Outcome {
        val toolsUsed = expectResearch || records.any {
            it.success && (it.name == "read_web_page" || it.name == "web_search")
        }
        val computed = records.filter { it.name == "arithmetic" && it.success }
            .mapNotNull { runCatching { JSONObject(it.output).get("result").toString() }.getOrNull() }
            .toSet()
        val scope = SemanticJudge.scopeOf(records, turn)
        // C5 Batch 3 (B): arithmetic receipts (result -> operands) from this turn's arithmetic tool.
        val calculations = records.filter { it.name == "arithmetic" && it.success }.mapNotNull { r ->
            runCatching { JSONObject(r.output) }.getOrNull()?.takeIf { it.has("a") && it.has("b") }?.let { o ->
                o.get("result").toString() to listOf(o.get("a").toString(), o.get("b").toString())
            }
        }.toMap()
        val checker = SourceSupportChecker()
        // C5.6: the dates a page declares for itself (read_web_page "page"), by sourceId; self-declared, not proof.
        val declared = records.filter { it.success && it.name == "read_web_page" }.mapNotNull { r ->
            runCatching { JSONObject(r.output) }.getOrNull()?.let { o ->
                val page = o.optJSONObject("declared") ?: o.optJSONObject("page") ?: return@let null
                o.optString("sourceId").takeIf { it.isNotBlank() && it != "null" }?.let { id ->
                    id to listOf("published", "modified").mapNotNull { k -> YEAR.find(page.optString(k))?.value?.toInt() }
                }
            }
        }.toMap()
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

            override fun declaredYears(sourceId: String): List<Int> = declared[sourceId].orEmpty()

            // C5.4: verdicts of this turn only (scope = the turn's own tool records).
            override fun assessment(claim: String, quotes: List<String>) = SemanticSupport.verdict(scope, claim, quotes)
        }
        return if (text == AnswerSourceFlow.RESPONSE_TRUNCATED_MARKER)
            ChatAnswerAssembler.Outcome.Legacy(text)
        else ChatAnswerAssembler.assemble(text, toolsUsed, quoteCheck, computed, calculations)
    }
}
