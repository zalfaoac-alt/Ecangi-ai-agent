package org.ecangi.agent.iaaa

import org.ecangi.agent.iaaa.screen.ScreenTap
import org.json.JSONObject
import org.json.JSONArray
import org.json.JSONTokener

data class ToolExecutionRecord(
    val id: String, val name: String, val success: Boolean, val output: String,
    val transportSuccess: Boolean = success
)

/** Interpret native receipt fields only. A returned success flag alone is not proof of a user goal. */
internal object ReturnedToolResult {
    fun record(call: NativeToolCall, output: String): ToolExecutionRecord =
        ToolExecutionRecord(call.id, call.name, acceptedReceipt(call.name, output) != null, output, transportSuccess = true)

    /** Shared affirmative receipt gate; acceptance is not evidence that the plan goal was fulfilled. */
    fun acceptedReceipt(tool: String, output: String): JSONObject? {
        val receipt = if ('\u0000' in output) null else runCatching {
            val tokener = JSONTokener(output)
            val obj = tokener.nextValue() as? JSONObject
            obj?.takeIf { tokener.nextClean() == '\u0000' && it.length() > 0 }
        }.getOrNull()
        return receipt?.takeIf { accepts(tool, it, output) }
    }

    private fun accepts(name: String, receipt: JSONObject, output: String): Boolean {
        // Unknown or explicitly negative control fields are not an affirmative result.
        if (listOf("ok", "success").any { receipt.has(it) && receipt.opt(it) != true }) return false
        if ((receipt.opt("status") as? String)?.trim()?.lowercase() in FAILED_STATES) return false
        if (!receipt.isNull("error")) return false
        return when (name) {
            "arithmetic" -> (receipt.opt("result") as? Number)?.toDouble()?.isFinite() == true
            "web_search" -> receipt.opt("results") is JSONArray
            "read_web_page", "read_document" -> receipt.opt("text") is String
            "read_saved_file" -> receipt.opt("content") is String
            "get_time" -> (receipt.opt("datetime") as? String)?.isNotBlank() == true
            "save_to_file", "create_document" -> receipt.opt("saved") == true
            "screen_tap" -> ScreenTap.completed(output)
            // Other modules still require a non-empty envelope; not verification of a claimed effect.
            else -> true
        }
    }

    private val FAILED_STATES = setOf("error", "failed", "denied", "blocked", "cancelled", "canceled")
}
