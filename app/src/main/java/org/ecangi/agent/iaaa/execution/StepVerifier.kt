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
    /** PARTIAL (audit T5-005): only part of what was asked was done ("N of M") — not verified, never retried on its own. */
    enum class Status { VERIFIED, EXECUTED, PARTIAL, FAILED }

    /**
     * The one rule for "succeeded" everywhere a success is claimed (voice outcome, required tool, action log).
     * Only a verified result counts: EXECUTED (ran, unproven) and PARTIAL (not all done) do not (audit B02).
     * ok stays for retry decisions only, where "not failed" is the question.
     */
    fun succeeded(verdict: Verdict): Boolean = verdict.verified
    /**
     * Corrective register B02 — one contract for every tool result: status; for a failure or partial result, its kind;
     * the evidence (the record the tool itself named: id, sourceId, project…); how many items were asked and done.
     */
    enum class Failure { TOOL_ERROR, REFUSED, EMPTY, NOTHING_DONE, PARTIAL, UNSUPPORTED }
    data class Verdict(val status: Status, val reason: String, val failure: Failure? = null,
                       val evidence: String = "", val requested: Int? = null, val done: Int? = null,
                       /** A failure the runner may try again later (a timeout, a busy resource); never a refusal. */
                       val retryable: Boolean = false) {
        constructor(ok: Boolean, reason: String) : this(if (ok) Status.VERIFIED else Status.FAILED, reason)
        constructor(ok: Boolean, reason: String, failure: Failure) : this(if (ok) Status.VERIFIED else Status.FAILED, reason, failure)
        val ok get() = status != Status.FAILED
        val verified get() = status == Status.VERIFIED
    }

    private val FAILURE_CODES = Regex("^(?:UNKNOWN_TOOL|FORBIDDEN|INVALID_ARGUMENT_JSON|APPROVAL_REQUIRED_OR_DENIED|MODULE_DISABLED|TOOL_FAILED|DUPLICATE_READ_CALL)")

    fun verify(tool: String, success: Boolean, output: String): Verdict {
        val verdict = judgeOutput(tool, success, output)
        if (verdict.failure != Failure.TOOL_ERROR) return verdict
        val kind = RetryPolicy.classify(output.trim())
        return verdict.copy(retryable = kind == RetryPolicy.Kind.TRANSIENT || kind == RetryPolicy.Kind.RESOURCE)
    }

    /** A verified tool receipt does not by itself prove the task step's explicit check. */
    internal fun verifyStep(step: ExecutionStore.Step, success: Boolean, output: String): Verdict {
        val toolVerdict = verify(step.tool, success, output)
        if (!toolVerdict.verified) return toolVerdict
        return when (StepCheckPolicy.evaluate(step, output)) {
            StepCheckPolicy.Result.MATCH -> toolVerdict
            StepCheckPolicy.Result.UNSUPPORTED -> toolVerdict.copy(status = Status.EXECUTED,
                reason = "step check has no automatic verifier; review required")
            StepCheckPolicy.Result.UNPROVEN -> toolVerdict.copy(status = Status.EXECUTED,
                reason = "evidence did not establish the step check; review required")
        }
    }

    private fun judgeOutput(tool: String, success: Boolean, output: String): Verdict {
        val out = output.trim()
        if (!success || FAILURE_CODES.containsMatchIn(out)) return Verdict(false, "the tool reported a failure: ${out.take(80)}", Failure.TOOL_ERROR)
        if (out.isEmpty()) return Verdict(false, "the tool returned nothing", Failure.EMPTY)
        if (ActionGate.isRefusal(out)) return Verdict(false, "refused by the safety gate", Failure.REFUSED)
        val json = runCatching { JSONObject(out) }.getOrNull()
        return withContract(judge(tool, json, out), json)
    }

    /** B02: the failure kind, the record the tool named, and the counts — read from the same output the verdict used. */
    private fun withContract(v: Verdict, json: JSONObject?): Verdict {
        val evidence = listOf("id", "new_id", "sourceId", "project").firstNotNullOfOrNull { k ->
            json?.optString(k)?.takeIf { it.isNotBlank() && it != "0" }?.let { "$k=$it" } } ?: ""
        val requested = json?.takeIf { it.has("requested") }?.optInt("requested")
        val done = if (json != null && requested != null) listOf("copied", "moved", "trashed", "restored").maxOf { k -> json.optInt(k) } else null
        val failure = when {
            v.failure != null -> v.failure
            v.status == Status.FAILED && nothingDone(json) -> Failure.NOTHING_DONE
            v.status == Status.FAILED -> Failure.TOOL_ERROR
            v.status == Status.PARTIAL -> Failure.PARTIAL
            else -> null
        }
        return v.copy(failure = failure, evidence = evidence, requested = requested, done = done)
    }

    private fun judge(tool: String, json: JSONObject?, out: String): Verdict {
        return when (tool) {
            "web_search" -> if ((json?.optJSONArray("results")?.length() ?: 0) > 0) ok("results found") else Verdict(false, "no search results")
            "read_web_page" -> if (json == null || json.isNull("sourceId") || json.optString("sourceId").isBlank()) Verdict(false, "page not read") else ok("page read")
            // Audit T5-003: the number must be the tool's own "result" field, not any digit in the text.
            "arithmetic" -> if (json != null && !json.has("error") && json.opt("result").let { it is Number || it?.toString()?.toDoubleOrNull() != null })
                ok("computed") else Verdict(false, "no computed result")
            // Audit T5-004: the tool reads the file back after writing it.
            "save_to_file" -> when {
                !saveReadBack(json) -> Verdict(false, "no confirmation that the file was saved and read back")
                pdfStructureOnly(json) -> Verdict(Status.EXECUTED, PDF_STRUCTURE_ONLY)
                json?.opt("content_verified") == false -> Verdict(Status.EXECUTED, "file saved; content not verified")
                else -> ok("file saved and read back")
            }
            // A research step is proven only by the quotes it kept from pages it read in that step (ResearchStep).
            // The task is stored before its id is returned: an id is proof it was recorded (not that it has finished).
            "task_start" -> if (json?.optString("taskId").orEmpty().isNotBlank()) ok("task recorded (saved, not yet finished)")
                else Verdict(false, "no task id came back, so nothing was recorded")
            ResearchStep.TOOL -> if ((json?.optJSONArray("citations")?.length() ?: 0) > 0) ok("supported by quotes from pages it read")
                else Verdict(false, "no claim could be supported by a page read in this step", Failure.UNSUPPORTED)
            "create_document" -> if (proves(tool, json)) ok("document saved and checked")
                else Verdict(false, "no confirmation of a saved and verified document")
            else -> when {
                json?.optBoolean("ok", true) == false || json?.has("error") == true || json?.optString("status") == "error" ->
                    Verdict(false, json!!.optString("error").ifBlank { json.optString("reason").ifBlank { "the tool said it failed" } })
                nothingDone(json) -> Verdict(false, "nothing was done: 0 of ${json!!.optInt("requested")}")
                partial(json) != null -> Verdict(Status.PARTIAL, partial(json)!!)
                proves(tool, json) -> ok("the tool returned the saved result")
                // Receiving an answer is not proof (an app opened for him, a tap done): reported as done, unverified.
                else -> Verdict(Status.EXECUTED, "ran without an error; no independent proof of the result")
            }
        }
    }

    internal const val PDF_STRUCTURE_ONLY = "PDF saved; only its structure was verified, not its text"

    private fun saveReadBack(j: JSONObject?): Boolean = j?.opt("saved") == true &&
        j.opt("readBack") == true && j.optLong("bytes") > 0 && !j.has("error")

    private fun pdfStructureOnly(j: JSONObject?): Boolean = j != null &&
        (j.optString("verification") == "structural" ||
            (j.optString("filename").endsWith(".pdf", ignoreCase = true) &&
                (j.opt("content_verified") != true || j.optString("verification") != "content")))

    private fun ok(why: String) = Verdict(true, why)

    /** Audit F11: asked for items and none were done is a failure, never an unverified success. */
    private fun nothingDone(j: JSONObject?): Boolean {
        if (j == null || !j.has("requested") || j.optInt("requested") <= 0) return false
        return listOf("copied", "moved", "trashed", "restored").all { !j.has(it) || j.optInt(it) == 0 }
    }

    /** "N of M" when the tool says it did fewer items than it was asked to do. */
    private fun partial(j: JSONObject?): String? {
        if (j == null || !j.has("requested")) return null
        val asked = j.optInt("requested"); val done = listOf("copied", "moved", "trashed", "restored").maxOf { j.optInt(it) }
        return if (done in 1 until asked) "only $done of $asked done" else null
    }

    /** Tools whose own output carries the record they created or changed (the proof). */
    private fun proves(tool: String, j: JSONObject?): Boolean = j != null && when (tool) {
        "remind_at", "schedule_daily" -> j.optString("id").isNotBlank()
        "cancel_schedule" -> j.optBoolean("cancelled") || j.optString("id").isNotBlank() && j.optBoolean("ok")
        "project_update" -> j.optBoolean("saved") || j.optString("project").isNotBlank() && j.optBoolean("ok")
        "create_document" -> !j.has("error") && j.optBoolean("ok", true) &&
            j.opt("saved") == true && j.opt("verified") == true
        "photos_copy" -> j.optInt("copied") > 0
        "photos_move" -> j.optInt("moved") > 0
        "photos_edit" -> j.optLong("new_id") > 0
        "photos_trash" -> j.optInt("trashed") > 0
        "photos_restore" -> j.optInt("restored") > 0
        else -> false
    }

    // Pre-upgrade stores may already contain DONE/verified=true from the old tool-only rule.
    private fun verifiedStep(step: ExecutionStore.Step): Boolean =
        step.state == ExecutionStore.StepState.DONE && step.verified == true &&
            verifyStep(step, true, if (step.tool == ResearchStep.TOOL) step.citations else step.output).verified

    /** The whole task: at least one step, all proven against exactly their stored checks. */
    fun allVerified(task: ExecutionStore.Task) = task.steps.isNotEmpty() && task.steps.all(::verifiedStep)

    /** Do not trust a pre-upgrade cursor if a prerequisite still lacks evidence or explicit owner reconciliation. */
    internal fun prerequisitesVerified(task: ExecutionStore.Task) = task.steps.take(task.next).all {
        verifiedStep(it) || (it.state == ExecutionStore.StepState.EXECUTED && it.ownerConfirmed)
    }

    /** Every step ran (possibly without proof). Empty plans are never completion evidence. */
    fun allDone(task: ExecutionStore.Task) = task.steps.isNotEmpty() &&
        task.steps.all { it.state == ExecutionStore.StepState.DONE || it.state == ExecutionStore.StepState.EXECUTED }

    /** A short, honest report: what was done and checked, and what was not. */
    fun report(task: ExecutionStore.Task): String = buildString {
        appendLine(task.goal)
        task.steps.forEachIndexed { i, s ->
            val proven = verifiedStep(s)
            val mark = when { proven -> "✓"
                s.state == ExecutionStore.StepState.DONE || s.state == ExecutionStore.StepState.EXECUTED -> "?"
                s.state == ExecutionStore.StepState.PARTIAL -> "◐"; s.state == ExecutionStore.StepState.FAILED -> "✗"; s.state == ExecutionStore.StepState.OUTCOME_UNKNOWN -> "⚠"; else -> "…" }
            val note = when (s.state) { ExecutionStore.StepState.EXECUTED -> " (تمّ دون تحقق مستقل)"
                ExecutionStore.StepState.PARTIAL -> " (تمّ جزئياً فقط: ${s.output.take(60)})"
                ExecutionStore.StepState.OUTCOME_UNKNOWN -> " (انقطع أثناء التنفيذ: تحقّق إن حصل)"
                ExecutionStore.StepState.DONE -> if (proven) "" else " (الشرط غير مُثبت بالأدلة المحفوظة)"; else -> "" }
            appendLine("$mark ${i + 1}. ${s.title}$note")
            // B03: an unverified step says what its check required, so "done" never hides what was not proven.
            if (!proven && s.check.isNotBlank()) appendLine("    الشرط: ${s.check}")
        }
    }.trim()
}
