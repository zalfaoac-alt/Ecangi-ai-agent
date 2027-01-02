package org.ecangi.agent.iaaa

import org.json.JSONArray
import org.json.JSONException
import org.ecangi.agent.iaaa.library.ResearchLibraryTool
import org.json.JSONObject
import org.json.JSONTokener
import java.util.logging.Logger

/**
 * Read-only, in-memory evidence pipeline for the current model answer.
 * Source text is supplied by read_web_page results and is never persisted here.
 */
class AnswerSourceFlow(
    private val linker: SentenceSourceLinker = SentenceSourceLinker(),
    private val checker: SourceSupportChecker = SourceSupportChecker()
) {
    enum class Status { SUPPORTED, LINKED_UNSUPPORTED, UNVERIFIED }

    data class Line(
        val text: String,
        val status: Status,
        val sourceId: String? = null,
        val quote: String? = null,
        val reason: String? = null,
        val type: String = "fact",
        val basis: List<Int> = emptyList(),
        val expression: String? = null,
        val result: Double? = null
    )

    data class StructuredResult(val lines: List<Line>?, val displayText: String)
    data class RetryResult(val raw: String, val result: StructuredResult, val retries: Int)

    /**
     * Exactly one validation-driven model retry; the callback receives only a reason code.
     * The raw final output stays internal so the caller can verify it at display time.
     */
    suspend fun verifyWithSingleRetry(
        raw: String,
        sources: Map<String, String>,
        retry: suspend (String) -> String,
        ensureRunning: () -> Unit = {}
    ): RetryResult {
        val initial = verifyClaims(raw, sources, ensureRunning)
        val reason = if (initial.lines == null)
            initial.displayText.substringAfter("(السبب: ", "json_parse_failed").substringBefore(')')
        else initial.lines.firstOrNull {
            it.reason in setOf("analysis_unsupported_basis", "analysis_single_source_comparison",
                "number_not_in_basis", "calc_mismatch", "quote_incomplete", "unverified_claim")
        }?.reason
        if (reason == null) return RetryResult(raw, initial, 0)
        ensureRunning()
        val revised = retry(reason)
        ensureRunning()
        return RetryResult(revised, verifyClaims(revised, sources, ensureRunning), 1)
    }

    private fun reject(reason: String): StructuredResult =
        StructuredResult(null, "تعذّر التحقق من الإجابة (السبب: $reason)")

    private fun invalidJson(length: Int): StructuredResult {
        // Never log the original model response, only its character count.
        Logger.getLogger("AnswerSourceFlow").warning("invalid_claim_json_length=$length")
        return reject("json_parse_failed")
    }

    /**
     * JSON claims are atomic, regardless of punctuation, URLs or line breaks.
     * Never return raw JSON, including when parsing or schema validation fails.
     */
    fun verifyClaims(
        raw: String,
        sources: Map<String, String>,
        ensureRunning: () -> Unit = {}
    ): StructuredResult {
        ensureRunning()
        if (raw == RESPONSE_TRUNCATED_MARKER) return reject("response_truncated")
        val unwrapped = raw.trim().removePrefix("```json").removePrefix("```")
            .removeSuffix("```").trim()
        val start = unwrapped.indexOf('[')
        val end = unwrapped.lastIndexOf(']')
        if (start < 0 || end < start) return invalidJson(raw.length)
        val payload = unwrapped.substring(start, end + 1)
        val verdicts = try {
            val tokener = JSONTokener(payload)
            val array = tokener.nextValue() as? JSONArray ?: return invalidJson(raw.length)
            if (tokener.nextClean() != '\u0000' || array.length() == 0)
                return invalidJson(raw.length)
            AnalysisClaimChecker(checker).verify(array, sources)
        } catch (_: JSONException) {
            return invalidJson(raw.length)
        }
        val lines = verdicts.map { row ->
            ensureRunning()
            Line(stripMarkdown(row.text),
                if (row.supported) Status.SUPPORTED else Status.UNVERIFIED,
                row.sourceId, row.quote, row.reason, row.type,
                row.basis, row.expression, row.result)
        }
        ensureRunning()
        // Preserve the existing fail-closed contract for invalid literal quotations.
        val invalidQuote = setOf("no_matching_quote", "text_not_quote", "quote_too_short", "quote_incomplete")
        val shown = lines.filter { it.type != "calc" }
        // Fail closed only when every displayed line has an invalid literal quotation;
        // otherwise such lines stay visible as UNVERIFIED (labelled «غير موثّق»), never as supported.
        val fatal = if (shown.isNotEmpty() && shown.all { it.reason in invalidQuote }) shown.first() else null
        if (fatal != null) return reject(if (fatal.reason == "no_matching_quote")
            "quote_not_found" else fatal.reason!!)
        val visible = lines.filter { it.type != "calc" }.joinToString("\n") { it.text }
        return StructuredResult(lines, visible)
    }

    /** Only pages this one request really read, from the web or out of the research library. */
    fun sessionSources(records: List<ToolExecutionRecord>): Map<String, String> {
        val sources = linkedMapOf<String, String>()
        for (record in records) {
            val kept = record.name == ResearchLibraryTool.NAME
            if ((record.name != "read_web_page" && !kept) || !record.success) continue
            val body = try { JSONObject(record.output) } catch (_: Exception) { continue }
            if (kept) {   // pages read at an earlier date and kept: the quote is checked the same way
                runCatching { ResearchLibraryTool.sources(body) }.getOrDefault(emptyMap())
                    .filterKeys(UUID_PATTERN::matches).forEach { (id, text) -> sources[id] = text }
                continue
            }
            if (body.optBoolean("success", false) && holdsPage(body))
                sources[body.optString("sourceId")] = body.optString("text")
        }
        return sources
    }

    private fun holdsPage(body: JSONObject): Boolean =
        UUID_PATTERN.matches(body.optString("sourceId")) && !body.isNull("text") && body.has("text")

    /**
     * The caller can inject a cancellation check so Stop interrupts the pipeline.
     * Every sentence remains represented; missing or mismatched evidence fails closed.
     */
    fun evaluate(
        answer: String,
        sourceTexts: Map<String, String>,
        ensureRunning: () -> Unit = {}
    ): List<Line> {
        ensureRunning()
        if (answer.isBlank()) return emptyList()
        val cleanedAnswer = stripMarkdown(answer)
        return linker.link(separatePostPunctuationTags(cleanedAnswer), sourceTexts.keys).map { sentence ->
            ensureRunning()
            val clean = sentence.copy(text = stripMarkdown(sentence.text).trim())
            if (clean.status != "LINKED") {
                Line(clean.text, Status.UNVERIFIED, reason = clean.reason)
            } else {
                val match = checker.check(clean, sourceTexts)
                if (match.status == "SUPPORTED" && match.sourceId != null &&
                    match.quote != null) {
                    Line(clean.text, Status.SUPPORTED, match.sourceId, match.quote)
                } else {
                    Line(clean.text, Status.LINKED_UNSUPPORTED, reason = "no_matching_quote")
                }
            }
        }.also { ensureRunning() }
    }

    /**
     * The approved linker handles a tag-only segment after punctuation, but
     * not one followed immediately by another sentence. Insert a boundary
     * after the whole tag run so tags attach to the preceding sentence.
     */
    private fun separatePostPunctuationTags(answer: String): String =
        POST_PUNCTUATION_TAGS.replace(answer) { it.value + "\n" }

    companion object {
        internal const val RESPONSE_TRUNCATED_MARKER = "\u0000IGNACIO_RESPONSE_TRUNCATED\u0000"
        // Formatting-only removal: source IDs and source texts are never rewritten.
        private val MARKDOWN_HEADING = Regex("""(?m)^[ \t]{0,3}#{1,6}[ \t]*""")
        fun stripMarkdown(text: String): String =
            text.replace(MARKDOWN_HEADING, "").replace("**", "").replace("`", "")

        private val POST_PUNCTUATION_TAGS =
            Regex("""[.!?؟۔][ \t]*(?:\[source:[^\]\r\n]+][ \t]*)+""")
        val UUID_PATTERN = Regex(
            """[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}"""
        )
    }
}
