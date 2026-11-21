package org.ecangi.agent.iaaa

import org.json.JSONObject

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
        private val MARKDOWN_HEADING = Regex("""(?m)^[ \\t]{0,3}#{1,6}[ \\t]*""")
        fun stripMarkdown(text: String): String =
            text.replace(MARKDOWN_HEADING, "").replace("**", "").replace("`", "")

        private val POST_PUNCTUATION_TAGS =
            Regex("""[.!?؟۔][ \t]*(?:\[source:[^\]\r\n]+][ \t]*)+""")
        val UUID_PATTERN = Regex(
            """[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}"""
        )
    }
}
