package org.ecangi.agent.iaaa.execution

import org.ecangi.agent.iaaa.ArithmeticNativeTool
import org.ecangi.agent.iaaa.ReturnedToolResult
import org.ecangi.agent.iaaa.governance.ActionGate
import org.json.JSONObject
import org.ecangi.agent.iaaa.schedule.ScheduleReceipt
import org.ecangi.agent.iaaa.photos.PhotoMoveReceipt

/**
 * Part 2 §2 (execution verification): a step counts as done only when its tool's own output shows it, never
 * because the model says so. Generic checks for every tool (no error, not empty, not a refusal) plus specific
 * ones for the tools whose success can be read from the output. The final report says which steps were verified.
 */
object StepVerifier {
    /** VERIFIED = the output proves the result; EXECUTED = the tool ran and reported no error, without proof. UNCONFIRMED = possible effect, hold for owner confirmation. */
    /** PARTIAL (audit T5-005): only part of what was asked was done ("N of M") — not verified, never retried on its own. */
    enum class Status { VERIFIED, EXECUTED, PARTIAL, UNCONFIRMED, FAILED }
    data class Verdict(val status: Status, val reason: String) {
        constructor(ok: Boolean, reason: String) : this(if (ok) Status.VERIFIED else Status.FAILED, reason)
        val ok get() = status != Status.FAILED && status != Status.UNCONFIRMED
        val verified get() = status == Status.VERIFIED
    }

    private val FAILURE_CODES = Regex("^(?:UNKNOWN_TOOL|FORBIDDEN|INVALID_ARGUMENT_JSON|APPROVAL_REQUIRED_OR_DENIED|MODULE_DISABLED|TOOL_FAILED|DUPLICATE_READ_CALL)")

    fun verify(tool: String, success: Boolean, output: String, arguments: JSONObject? = null): Verdict {
        val out = output.trim()
        if (out == "APPROVAL_PREVIEW_TOO_LARGE") return Verdict(false, out)
        if (!success || FAILURE_CODES.containsMatchIn(out)) return Verdict(false, "the tool reported a failure: ${out.take(80)}")
        if (out.isEmpty()) return Verdict(false, "the tool returned nothing")
        if (ActionGate.isRefusal(out)) return Verdict(false, "refused by the safety gate")
        // A caller's transport-success flag does not override an explicitly failed web receipt.
        val json = if (tool == "web_search" || tool == "read_web_page") {
            ReturnedToolResult.acceptedReceipt(tool, out)
                ?: return Verdict(false, "the web tool did not return an affirmative receipt")
        } else runCatching { JSONObject(out) }.getOrNull()
        return when (tool) {
            "web_search" -> if ((json?.optJSONArray("results")?.length() ?: 0) > 0) ok("results found") else Verdict(false, "no search results")
            "read_web_page" -> if ((json?.opt("sourceId") as? String).isNullOrBlank()) Verdict(false, "page not read") else ok("page read")
            "arithmetic" -> arithmeticReceipt(json, arguments)
            "save_to_file" -> savedFile(json, arguments)
            "remind_at", "schedule_daily", "cancel_schedule" -> when {
                json?.has("error") == true || json?.opt("ok") == false -> Verdict(false, "the schedule tool reported a failure")
                ScheduleReceipt.matches(tool, json, arguments) -> ok("matching local schedule state confirmed; device delivery not verified")
                arguments == null && ScheduleReceipt.hasLocalState(tool, json) ->
                    Verdict(Status.EXECUTED, "local schedule recorded; requested arguments and delivery not independently verified")
                else -> Verdict(Status.UNCONFIRMED, "the requested schedule change was not confirmed on disk")
            }
            "photos_move" -> photoMove(json, arguments)
            "forget" -> forgetReceipt(json)
            "create_document" -> if (proves(tool, json)) ok("document saved and checked")
                else Verdict(false, "no confirmation of a saved and verified document")
            else -> when {
                json?.optBoolean("ok", true) == false || json?.has("error") == true -> Verdict(false, json!!.optString("error").ifBlank { "the tool said it failed" })
                partial(json) != null -> Verdict(Status.PARTIAL, partial(json)!!)
                proves(tool, json) -> ok("the tool returned the saved result")
                // Receiving an answer is not proof (an app opened for him, a tap done): reported as done, unverified.
                else -> Verdict(Status.EXECUTED, "ran without an error; no independent proof of the result")
            }
        }
    }

    private fun arithmeticReceipt(receipt: JSONObject?, arguments: JSONObject?): Verdict {
        if (receipt == null || receipt.has("error") || receipt.opt("ok") == false || receipt.opt("success") == false)
            return Verdict(false, "the arithmetic tool did not report a usable result")
        val raw = receipt.opt("result")
        val reported = when (raw) {
            is Number -> raw.toDouble()
            is String -> if (arguments == null) raw.toDoubleOrNull() else null
            else -> null
        }?.takeIf { it.isFinite() } ?: return Verdict(false, "no finite computed result")
        if (arguments == null)
            return Verdict(Status.EXECUTED, "arithmetic result reported; original operands unavailable")
        val expected = runCatching { ArithmeticNativeTool.compute(arguments) }.getOrNull()
            ?: return Verdict(false, "invalid or unsupported arithmetic arguments")
        return if (reported == expected) ok("result matches the requested operation and operands")
            else Verdict(false, "result does not match the requested operation and operands")
    }

    /** A successful forget is a move to memory trash, never proof of permanent deletion. */
    private fun forgetReceipt(receipt: JSONObject?): Verdict {
        if (receipt?.opt("ok") == false || receipt?.has("error") == true || receipt?.opt("status") == "error")
            return Verdict(false, "memory removal failed")
        val count = when (val raw = receipt?.opt("removed")) {
            is Int -> raw.toLong()
            is Long -> raw
            else -> null
        }
        if (receipt?.opt("status") != "ok" || count == null || count < 0)
            return Verdict(Status.UNCONFIRMED, "no valid memory-trash receipt")
        if (count == 0L) return Verdict(false, "no memory entry was moved to trash")
        return ok("memory entries moved to trash")
    }

    private fun savedFile(receipt: JSONObject?, arguments: JSONObject?): Verdict {
        if (receipt == null || receipt.has("error") || receipt.opt("ok") == false || receipt.opt("saved") != true ||
            receipt.opt("readBack") != true || (receipt.opt("bytes") as? Number)?.toLong()?.let { it > 0 } != true)
            return Verdict(false, "no confirmation that the file was saved and read back")
        val name = receipt.opt("filename") as? String
        if (arguments != null) {
            val expected = arguments.opt("filename") as? String
            if (expected == null || name != expected)
                return Verdict(Status.UNCONFIRMED, "read-back does not match the requested filename")
            if (name.endsWith(".txt")) {
                val content = (arguments.opt("content") as? String)?.toByteArray(Charsets.UTF_8)
                if (content == null || receipt.optLong("bytes") != content.size.toLong() ||
                    receipt.opt("content_sha256") != org.ecangi.agent.iaaa.FileWriteProof.digest(content))
                    return Verdict(Status.UNCONFIRMED, "read-back does not match the requested file contents")
                return ok("requested file name and contents matched")
            }
        }
        return when {
            name?.endsWith(".pdf") == true -> Verdict(Status.EXECUTED, "PDF structure read back; contents not verified")
            arguments == null && (name ?: receipt.optString("name")).endsWith(".txt") -> ok("text read-back reported; original goal not independently checked")
            else -> Verdict(Status.EXECUTED, "file read-back reported; original goal not independently verified")
        }
    }

    private fun photoMove(json: JSONObject?, arguments: JSONObject?): Verdict {
        val receipt = json ?: return Verdict(Status.UNCONFIRMED, "no per-item destination readback")
        if (receipt.has("error") || receipt.opt("ok") == false)
            return Verdict(false, "the move tool reported an error")
        val result = PhotoMoveReceipt.parse(receipt)
            ?: return Verdict(Status.UNCONFIRMED, "no per-item destination readback")
        if (arguments != null) {
            val request = PhotoMoveReceipt.request(arguments)
            if (request == null || request.ids.size != result.requested || request.album != receipt.opt("album") ||
                request.identity != receipt.opt("requested_ids_sha256"))
                return Verdict(Status.UNCONFIRMED, "read-back does not match the requested photos and destination")
        }
        val checked = result.moved + result.alreadyThere
        return when {
            checked == result.requested && arguments != null -> ok("all requested photo locations read back in the named destination")
            checked == result.requested -> Verdict(Status.EXECUTED, "destination read-back reported; the original photo request was not independently matched")
            checked > 0 -> Verdict(Status.PARTIAL, "only $checked of ${result.requested} confirmed in destination")
            else -> Verdict(Status.UNCONFIRMED, "destination is not confirmed")
        }
    }

    private fun ok(why: String) = Verdict(true, why)

    /** "N of M" when the tool says it did fewer items than it was asked to do. */
    private fun partial(j: JSONObject?): String? {
        if (j == null || !j.has("requested")) return null
        val asked = j.optInt("requested"); val done = listOf("copied", "moved", "trashed", "restored").maxOf { j.optInt(it) }
        return if (done in 1 until asked) "only $done of $asked done" else null
    }

    /** Tools whose own output carries the record they created or changed (the proof). */
    private fun proves(tool: String, j: JSONObject?): Boolean = j != null && when (tool) {
        "project_update" -> j.optBoolean("saved") || j.optString("project").isNotBlank() && j.optBoolean("ok")
        "create_document" -> !j.has("error") && j.optBoolean("ok", true) &&
            j.opt("saved") == true && j.opt("verified") == true
        "photos_copy" -> j.optInt("copied") > 0
        "photos_edit" -> j.optLong("new_id") > 0
        "photos_trash" -> j.optInt("trashed") > 0
        "photos_restore" -> j.optInt("restored") > 0
        else -> false
    }

    /** The whole task: every step done and verified. */
    fun allVerified(task: ExecutionStore.Task) = task.steps.isNotEmpty() && task.steps.all { it.state == ExecutionStore.StepState.DONE && it.verified == true }

    /** Every step done, some without independent proof (the report says which). */
    fun allDone(task: ExecutionStore.Task) = task.steps.isNotEmpty() && task.steps.all { it.state == ExecutionStore.StepState.DONE || it.state == ExecutionStore.StepState.EXECUTED }

    /** A short, honest report: what was done and checked, and what was not. */
    fun report(task: ExecutionStore.Task): String = buildString {
        appendLine(task.goal)
        task.steps.forEachIndexed { i, s ->
            val mark = when { s.state == ExecutionStore.StepState.DONE && s.verified == true -> "✓"
                s.state == ExecutionStore.StepState.DONE || s.state == ExecutionStore.StepState.EXECUTED -> "?"
                s.state == ExecutionStore.StepState.PARTIAL -> "◐"; s.state == ExecutionStore.StepState.FAILED -> "✗"; s.state == ExecutionStore.StepState.OUTCOME_UNKNOWN -> "⚠"; else -> "…" }
            val note = when (s.state) { ExecutionStore.StepState.EXECUTED -> " (تمّ دون تحقق مستقل)"
                ExecutionStore.StepState.PARTIAL -> " (تمّ جزئياً فقط: ${s.output.take(60)})"
                ExecutionStore.StepState.OUTCOME_UNKNOWN -> " (انقطع أثناء التنفيذ: تحقّق إن حصل)"; else -> "" }
            appendLine("$mark ${i + 1}. ${s.title}$note")
        }
        if (task.goalId.isBlank() && allDone(task)) {
            appendLine(when {
                task.resultConfirmed && task.ownerText.isNotBlank() -> "أكّد المالك تحقق الهدف الأصلي."
                task.resultConfirmed -> "أكّد المالك النتيجة المعروضة."
                task.ownerText.isBlank() -> "الطلب الأصلي غير متاح؛ نتائج الخطوات لا تثبت تحققه."
                else -> "نتائج الخطوات لا تثبت تحقق الهدف الأصلي؛ تأكيد المالك مطلوب."
            })
        }
    }.trim()
}
