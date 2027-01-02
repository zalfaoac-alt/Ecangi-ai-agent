package org.ecangi.agent.iaaa

import org.ecangi.agent.iaaa.screen.ScreenTap
import org.json.JSONObject

data class ToolExecutionRecord(
    val id: String, val name: String, val success: Boolean, val output: String,
    val transportSuccess: Boolean = success,
    val actionVerdict: org.ecangi.agent.iaaa.execution.StepVerifier.Verdict? = null,
    val actionReportRendered: Boolean = false,
    val purpose: String? = null,
    val localConnectorSummary: String? = null,
    /** What the tool was asked, as the mind wrote it; for the checks of this reply only. */
    val asked: String? = null
)

/** Interpret native receipt fields only. A returned success flag alone is not proof of a user goal. */
internal object ReturnedToolResult {
    fun record(call: NativeToolCall, output: String): ToolExecutionRecord {
        val receipt = StrictJson.objectOrNull(output)
        val reportedFailure = receipt?.let {
            refusedFlag(it, "ok") || refusedFlag(it, "success") || it.opt("status") == "error" ||
                it.optJSONObject("error") != null || (it.opt("error") as? String)?.isNotBlank() == true ||
                (call.name in FILE_WRITES && refusedFlag(it, "saved"))
        } == true
        // EAG-002: every native tool answers with a JSON receipt object. Anything else (plain text, a list, a
        // truncated or
        // concatenated payload) is not a receipt, so it can never count as success, whatever its words say.
        val success = receipt != null && !reportedFailure && (call.name != "screen_tap" || ScreenTap.completed(output))
        val purpose = if (call.name == "web_search") try {
            JSONObject(call.arguments).opt("purpose").takeIf { it == "counter" } as? String
        } catch (_: org.json.JSONException) { null } else null
        return ToolExecutionRecord(call.id, call.name, success, output, transportSuccess = true, purpose = purpose)
    }

    /** For engines that call a tool without a model call id (deep research). */
    fun record(id: String, name: String, output: String): ToolExecutionRecord = record(
        NativeToolCall(id, name, "{}"), output)

    /** Keep the original receipt for native verification. Only the copy sent to the model is bounded.
     * A long saved-file result must remain JSON and explicitly disclose model-side text truncation. */
    fun modelOutput(record: ToolExecutionRecord): String {
        val told = org.ecangi.agent.iaaa.mind.OwnerRequest.told(record.output)
        val limit = if (record.name in setOf("read_web_page", "research_library")) 64_000 else 8_000
        val raw = record.output
        val page = record.name == "read_web_page" && (raw.length > limit || "\"from\":" in raw)
        return told ?: (if (page) pageWindow(raw, limit) else null)
            ?: nativeProjection(record.name, raw, limit) ?: if (raw.length <= limit || record.name !in setOf("read_saved_file",
            "read_document"))
            boundedPreview(raw, limit)
        else boundedSavedFile(raw, if (record.name == "read_document") "text" else "content", limit)
    }

    /** A long page reaches the model in parts it asks for; the receipt keeps the whole page for the checks. */
    private fun pageWindow(raw: String, limit: Int): String? {
        val page = StrictJson.objectOrNull(raw)
        val text = page?.opt("text") as? String ?: return null
        val from = (page.opt("from") as? Int ?: 0).coerceAtMost(text.length)
        fun part(end: Int) = JSONObject(raw).put("text", text.substring(from, end)).put("from", from).put(
            "page_chars", text.length)
            .apply { if (end < text.length) put("next_from", end) }.toString()
        var fits = part(text.length).takeIf { it.length <= limit }
        // JSON escapes may lengthen the text: shrink the part until it fits.
        var size = limit
        while (fits == null && size > 0) {
            val end = minOf(text.length, from + size).let { if (it in from + 2 until text.length && text[it - 1]
                .isHighSurrogate()) it - 1 else it }
            val out = part(end)
            fits = out.takeIf { it.length <= limit }
            size -= maxOf(1, out.length - limit)
        }
        return fits
    }

    private fun nativeProjection(name: String, raw: String, limit: Int): String? {
        if (name !in setOf("composio_execute", "gmail_list")) return null
        // Native rendering keeps private provider data out of the model loop.
        val json = StrictJson.objectOrNull(raw)
        return if (json == null) JSONObject()
            .put("status", "error").put("reason", "Malformed private connector receipt")
            .put("data_not_sent_to_model", true).toString()
        else json.takeIf { it.has("data") }?.let {
            it.remove("data")
            boundedPreview(it.put("data_not_sent_to_model", true).toString(), limit)
        }
    }

    private fun boundedSavedFile(raw: String, textKey: String, limit: Int): String {
        val json = runCatching { JSONObject(raw) }.getOrNull()
        val content = json?.opt(textKey) as? String
        if (json == null || content == null)
            return JSONObject().put("status", "error")
                .put("reason", "Saved-file receipt exceeds the model budget and cannot be represented safely.")
                .toString()
        json.put("model_text_truncated", true).put("original_text_chars", content.length)
            .put("model_coverage_note", "Page coverage describes native extraction, not the full text available to the model. Only a prefix is included here; do not claim to have read omitted text.")
        fun prefix(n: Int): String {
            val end = if (n > 0 && n < content.length && Character.isHighSurrogate(content[n - 1])) n - 1 else n
            return json.put(textKey, content.substring(0, end)).toString()
        }
        var best = prefix(0)
        if (best.length > limit) return JSONObject().put("status", "error")
            .put("reason", "Saved-file receipt metadata exceeds model budget; no extracted text supplied.")
            .put("model_text_truncated", true).toString()
        var low = 1
        var high = minOf(content.length, limit)
        while (low <= high) {
            val mid = low + (high - low) / 2
            val candidate = prefix(mid)
            if (candidate.length <= limit) { best = candidate; low = mid + 1 }
            else high = mid - 1
        }
        return best
    }

    /** A receipt prefix is untrusted incomplete evidence, not a complete JSON result. Keep the native original. */
    private fun boundedPreview(raw: String, limit: Int): String {
        if (raw.length <= limit) return raw
        val envelope = JSONObject().put("model_payload_truncated", true).put("original_chars", raw.length)
            .put("model_coverage_note",
                "Only a prefix is available. Do not claim the omitted content was read or verified.")
        fun prefix(n: Int): String {
            val end = if (n in 1 until raw.length && raw[n - 1].isHighSurrogate()) n - 1 else n
            return envelope.put("untrusted_prefix", raw.substring(0, end)).toString()
        }
        var best = prefix(0)
        var low = 1
        var high = minOf(raw.length, limit)
        while (low <= high) {
            val mid = low + (high - low) / 2
            val candidate = prefix(mid)
            if (candidate.length <= limit) { best = candidate; low = mid + 1 } else high = mid - 1
        }
        return best
    }

    /** Missing is allowed for native receipts without this field; any explicit value other than true fails closed. */
    private fun refusedFlag(receipt: JSONObject, key: String): Boolean =
        receipt.has(key) && receipt.opt(key) != true

    private val FILE_WRITES = setOf("save_to_file", "create_document", "edit_document")
}
