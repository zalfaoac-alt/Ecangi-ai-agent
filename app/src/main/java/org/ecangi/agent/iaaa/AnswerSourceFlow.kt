package org.ecangi.agent.iaaa

import org.json.JSONArray
import org.json.JSONException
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
        val reason: String? = null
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
        if (initial.lines != null) return RetryResult(raw, initial, 0)
        val reason = initial.displayText.substringAfter("(السبب: ", "json_parse_failed")
            .substringBefore(')')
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
        val unwrapped = raw.trim().removePrefix("```json").removePrefix("```")
            .removeSuffix("```").trim()
        val start = unwrapped.indexOf('[')
        val end = unwrapped.lastIndexOf(']')
        if (start < 0 || end < start) return invalidJson(raw.length)
        val payload = unwrapped.substring(start, end + 1)
        val claims = try {
            val tokener = JSONTokener(payload)
            val array = tokener.nextValue() as? JSONArray ?: return invalidJson(raw.length)
            if (tokener.nextClean() != '\u0000' || array.length() == 0)
                return invalidJson(raw.length)
            (0 until array.length()).map { index ->
                val item = array.optJSONObject(index) ?: return invalidJson(raw.length)
                if (item.length() != 3 || !item.has("text") ||
                    !item.has("quote") || !item.has("sourceId")) return invalidJson(raw.length)
                val text = item.get("text") as? String ?: return invalidJson(raw.length)
                if (text.isBlank()) return invalidJson(raw.length)
                val rawQuote = item.get("quote")
                val quote = when (rawQuote) {
                    JSONObject.NULL -> null
                    is String -> rawQuote
                    else -> return invalidJson(raw.length)
                }
                val rawId = item.get("sourceId")
                val id = when (rawId) {
                    JSONObject.NULL -> null
                    is String -> rawId
                    else -> return invalidJson(raw.length)
                }
                Triple(stripMarkdown(text), quote, id)
            }
        } catch (_: JSONException) {
            return invalidJson(raw.length)
        }

        val lines = claims.map { (text, quote, id) ->
            ensureRunning()
            when {
                quote.isNullOrBlank() ->
                    Line(text, Status.UNVERIFIED, reason = "missing_quote")
                id.isNullOrBlank() ->
                    Line(text, Status.UNVERIFIED, reason = "missing_source_id")
                !UUID_PATTERN.matches(id) || !sources.containsKey(id) ->
                    Line(text, Status.UNVERIFIED, reason = "unknown_source")
                !checker.textContainsQuote(text, quote) &&
                    !checker.textContainsQuote(text.replace('ة', 'ه'), quote.replace('ة', 'ه')) ->
                    Line(text, Status.UNVERIFIED, reason = "text_not_quote")
                else -> {
                    val result = checker.checkLiteralQuote(id, quote, sources)
                    if (result.status == "SUPPORTED") {
                        Line(text, Status.SUPPORTED, result.sourceId, result.quote)
                    } else {
                        Line(text, Status.UNVERIFIED, reason = result.reason)
                    }
                }
            }
        }
        ensureRunning()
        // Reject the entire answer on an evidence mismatch: never show the model claim.
        val failed = lines.firstOrNull {
            it.reason == "no_matching_quote" || it.reason == "text_not_quote" ||
                it.reason == "quote_too_short"
        }
        if (failed != null) {
            return reject(if (failed.reason == "no_matching_quote") "quote_not_found" else failed.reason!!)
        }
        return StructuredResult(lines, lines.joinToString("\n") { it.text })
    }

    /** Includes only successful read_web_page observations from this one request. */
    fun sessionSources(records: List<ToolExecutionRecord>): Map<String, String> {
        val sources = linkedMapOf<String, String>()
        for (record in records) {
            if (record.name != "read_web_page" || !record.success) continue
            val body = try { JSONObject(record.output) } catch (_: Exception) { continue }
            if (!body.optBoolean("success", false)) continue
            val id = body.optString("sourceId")
            if (!UUID_PATTERN.matches(id) || body.isNull("text") || !body.has("text")) continue
            sources[id] = body.optString("text")
        }
        return sources
    }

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
