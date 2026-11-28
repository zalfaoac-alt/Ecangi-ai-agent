package org.ecangi.agent.iaaa.execution

import org.ecangi.agent.iaaa.governance.ActionGate
import org.json.JSONObject

/**
 * Part 2 §2 (execution verification): a step counts as done only when its tool's own output shows it, never
 * because the model says so. Generic checks for every tool (no error, not empty, not a refusal) plus specific
 * ones for the tools whose success can be read from the output. The final report says which steps were verified.
 */
object StepVerifier {
    /** VERIFIED = the output proves the result; EXECUTED = the tool ran and reported no error, without proof; FAILED. */
    enum class Status { VERIFIED, EXECUTED, FAILED }
    data class Verdict(val status: Status, val reason: String) {
        constructor(ok: Boolean, reason: String) : this(if (ok) Status.VERIFIED else Status.FAILED, reason)
        val ok get() = status != Status.FAILED
        val verified get() = status == Status.VERIFIED
    }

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
            "create_document" -> if (proves(tool, json)) ok("document saved and checked")
                else Verdict(false, "no confirmation of a saved and verified document")
            else -> when {
                json?.optBoolean("ok", true) == false || json?.has("error") == true -> Verdict(false, json!!.optString("error").ifBlank { "the tool said it failed" })
                proves(tool, json) -> ok("the tool returned the saved result")
                // Receiving an answer is not proof (an app opened for him, a tap done): reported as done, unverified.
                else -> Verdict(Status.EXECUTED, "ran without an error; no independent proof of the result")
            }
        }
    }

    private fun ok(why: String) = Verdict(true, why)

    /** Tools whose own output carries the record they created or changed (the proof). */
    private fun proves(tool: String, j: JSONObject?): Boolean = j != null && when (tool) {
        "remind_at", "schedule_daily" -> j.optString("id").isNotBlank()
        "cancel_schedule" -> j.optBoolean("cancelled") || j.optString("id").isNotBlank() && j.optBoolean("ok")
        "project_update" -> j.optBoolean("saved") || j.optString("project").isNotBlank() && j.optBoolean("ok")
        "create_document" -> j.opt("saved") == true && j.opt("verified") == true
        "photos_copy" -> j.optInt("copied") > 0
        "photos_move" -> j.optInt("moved") > 0
        "photos_edit" -> j.optLong("new_id") > 0
        "photos_trash" -> j.optInt("trashed") > 0
        "photos_restore" -> j.optInt("restored") > 0
        else -> false
    }

    /** The whole task: every step done and verified. */
    fun allVerified(task: ExecutionStore.Task) = task.steps.all { it.state == ExecutionStore.StepState.DONE && it.verified == true }

    /** Every step done, some without independent proof (the report says which). */
    fun allDone(task: ExecutionStore.Task) = task.steps.all { it.state == ExecutionStore.StepState.DONE || it.state == ExecutionStore.StepState.EXECUTED }

    /** A short, honest report: what was done and checked, and what was not. */
    fun report(task: ExecutionStore.Task): String = buildString {
        appendLine(task.goal)
        task.steps.forEachIndexed { i, s ->
            val mark = when { s.state == ExecutionStore.StepState.DONE && s.verified == true -> "✓"
                s.state == ExecutionStore.StepState.DONE || s.state == ExecutionStore.StepState.EXECUTED -> "?"
                s.state == ExecutionStore.StepState.FAILED -> "✗"; s.state == ExecutionStore.StepState.OUTCOME_UNKNOWN -> "⚠"; else -> "…" }
            val note = when (s.state) { ExecutionStore.StepState.EXECUTED -> " (تمّ دون تحقق مستقل)"
                ExecutionStore.StepState.OUTCOME_UNKNOWN -> " (انقطع أثناء التنفيذ: تحقّق إن حصل)"; else -> "" }
            appendLine("$mark ${i + 1}. ${s.title}$note")
        }
    }.trim()
}
