package org.ecangi.agent.iaaa

import org.ecangi.agent.iaaa.screen.ScreenTap
import org.json.JSONObject
import org.json.JSONTokener

data class ToolExecutionRecord(
    val id: String, val name: String, val success: Boolean, val output: String,
    val transportSuccess: Boolean = success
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
        val success = !reportedFailure && (call.name != "screen_tap" || ScreenTap.completed(output))
        return ToolExecutionRecord(call.id, call.name, success, output, transportSuccess = true)
    }

    private val FILE_WRITES = setOf("save_to_file", "create_document")
}
