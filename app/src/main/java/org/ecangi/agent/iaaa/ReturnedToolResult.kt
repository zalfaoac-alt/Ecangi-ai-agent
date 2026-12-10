package org.ecangi.agent.iaaa

import org.ecangi.agent.iaaa.screen.ScreenTap
import org.json.JSONObject
import org.json.JSONTokener

data class ToolExecutionRecord(
    val id: String, val name: String, val success: Boolean, val output: String,
    val transportSuccess: Boolean = success,
    val actionVerdict: org.ecangi.agent.iaaa.execution.StepVerifier.Verdict? = null,
    val actionReportRendered: Boolean = false
)

/** Interpret native receipt fields only. A returned success flag alone is not proof of a user goal. */
internal object ReturnedToolResult {
    fun record(call: NativeToolCall, output: String): ToolExecutionRecord {
        val receipt = runCatching {
            val tokener = JSONTokener(output)
            val obj = tokener.nextValue() as? JSONObject
            obj?.takeIf { tokener.nextClean() == '\u0000' }
        }.getOrNull()
        val reportedFailure = receipt?.let {
            it.opt("ok") == false || it.opt("success") == false || it.opt("status") == "error" ||
                it.optJSONObject("error") != null || (it.opt("error") as? String)?.isNotBlank() == true ||
                (call.name in FILE_WRITES && it.opt("saved") == false)
        } == true
        // EAG-002: every native tool answers with a JSON receipt object. Anything else (plain text, a list, a truncated or
        // concatenated payload) is not a receipt, so it can never count as success, whatever its words say.
        val success = receipt != null && !reportedFailure && (call.name != "screen_tap" || ScreenTap.completed(output))
        return ToolExecutionRecord(call.id, call.name, success, output, transportSuccess = true)
    }

    /** For engines that call a tool without a model call id (deep research). */
    fun record(id: String, name: String, output: String): ToolExecutionRecord = record(NativeToolCall(id, name, "{}"), output)

    private val FILE_WRITES = setOf("save_to_file", "create_document")
}
