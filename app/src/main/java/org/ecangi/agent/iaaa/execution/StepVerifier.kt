package org.ecangi.agent.iaaa.execution

import org.ecangi.agent.iaaa.governance.ActionGate
import org.json.JSONObject

/**
 * Part 2 §2 (execution verification): a step counts as done only when its tool's own output shows it, never
 * because the model says so. Generic checks for every tool (no error, not empty, not a refusal) plus specific
 * ones for the tools whose success can be read from the output. The final report says which steps were verified.
 */
object StepVerifier {
    data class Verdict(val ok: Boolean, val reason: String)

    private val FAILURE_CODES = Regex("^(?:UNKNOWN_TOOL|FORBIDDEN|INVALID_ARGUMENT_JSON|APPROVAL_REQUIRED_OR_DENIED|MODULE_DISABLED|TOOL_FAILED|DUPLICATE_READ_CALL)")

    fun verify(tool: String, success: Boolean, output: String): Verdict {
        val out = output.trim()
        if (!success || FAILURE_CODES.containsMatchIn(out)) return Verdict(false, "the tool reported a failure: ${out.take(80)}")
        if (out.isEmpty()) return Verdict(false, "the tool returned nothing")
        if (ActionGate.isRefusal(out)) return Verdict(false, "refused by the safety gate")
        val json = runCatching { JSONObject(out) }.getOrNull()
        return when (tool) {
            "web_search" -> if ((json?.optJSONArray("results")?.length() ?: 0) > 0) ok("results found") else Verdict(false, "no search results")
            "read_web_page" -> if (json == null || json.isNull("sourceId") || json.optString("sourceId").isBlank()) Verdict(false, "page not read") else ok("page read")
            "arithmetic" -> if (Regex("-?\\d").containsMatchIn(out)) ok("computed") else Verdict(false, "no number in the result")
            "save_to_file" -> if (json?.optBoolean("saved") == true) ok("file saved") else Verdict(false, "no confirmation that the file was saved")
            else -> if (json?.optBoolean("ok", true) == false || json?.has("error") == true) Verdict(false, json!!.optString("error").ifBlank { "the tool said it failed" })
                else ok("tool output received")
        }
    }

    private fun ok(why: String) = Verdict(true, why)

    /** The whole task: every step done and verified. */
    fun allVerified(task: ExecutionStore.Task) = task.steps.all { it.state == ExecutionStore.StepState.DONE && it.verified == true }

    /** A short, honest report: what was done and checked, and what was not. */
    fun report(task: ExecutionStore.Task): String = buildString {
        appendLine(task.goal)
        task.steps.forEachIndexed { i, s ->
            val mark = when { s.state == ExecutionStore.StepState.DONE && s.verified == true -> "✓"; s.state == ExecutionStore.StepState.DONE -> "?"
                s.state == ExecutionStore.StepState.FAILED -> "✗"; else -> "…" }
            appendLine("$mark ${i + 1}. ${s.title}")
        }
    }.trim()
}
