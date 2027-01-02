package org.ecangi.agent.iaaa.execution

import org.ecangi.agent.cleanv2.tr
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

    private val FAILURE_CODES = Regex("^(?:UNKNOWN_TOOL|FORBIDDEN|INVALID_ARGUMENT_JSON|APPROVAL_REQUIRED_OR_DENIED|DENIED_BY_OWNER|FINANCIAL_ACTIONS_DISABLED|OWNER_ABSOLUTE_BAN|MODULE_DISABLED|STRICT_LOCAL|TOOL_FAILED|DUPLICATE_READ_CALL)")

    private fun external(receipt: JSONObject?, success: Boolean, arguments: JSONObject?): Verdict = when {
        receipt?.opt("result_type") == "OUTCOME_UNKNOWN" -> Verdict(Status.UNCONFIRMED, "External effect unknown; do not retry")
        success && receipt?.opt("result_type") == "completed" && receipt.opt("success") == true &&
            !contradictsSuccess(receipt) &&
            receipt.opt("toolkit") is String && receipt.opt("slug") is String &&
            (arguments == null || receipt.opt("slug") == arguments.opt("tool_slug")) ->
            Verdict(Status.EXECUTED, "External app reported completion, not independently verified")
        else -> Verdict(Status.FAILED, "External tool did not report matching completion")
    }

    fun verify(tool: String, success: Boolean, output: String, arguments: JSONObject? = null): Verdict {
        val out = output.trim()
        if (tool == "composio_execute") return external(runCatching { JSONObject(out) }.getOrNull(), success, arguments)
        if (out == "APPROVAL_PREVIEW_TOO_LARGE") return Verdict(false, out)
        if (!success || FAILURE_CODES.containsMatchIn(out)) return Verdict(false, "the tool reported a failure: ${out.take(80)}")
        if (out.isEmpty()) return Verdict(false, "the tool returned nothing")
        if (ActionGate.isRefusal(out)) return Verdict(false, "refused by the safety gate")
        val json = runCatching { JSONObject(out) }.getOrNull()
        if (org.ecangi.agent.iaaa.phone.PhoneLaunchReceipt.supports(tool) &&
            json?.opt("receipt") == org.ecangi.agent.iaaa.phone.PhoneLaunchReceipt.SCHEMA)
            return org.ecangi.agent.iaaa.phone.PhoneLaunchReceipt.verdict(tool, json)
        return when (tool) {
            "controlled_improvement" -> labJournal(json, arguments)
            "web_search" -> if (validSearch(json)) ok("results found") else Verdict(false, "no verified search results")
            "read_web_page" -> if (validPage(json)) ok("page read") else Verdict(false, "page not read")
            // A result must be the tool's own finite number, never a textual or overflowed non-number.
            "arithmetic" -> if (json?.takeIf { !contradictsSuccess(it) && finiteNumber(it.opt("result")) &&
                    org.ecangi.agent.iaaa.arithmeticAnswers(it, arguments) } != null)
                ok("computed") else Verdict(false, "no computed result")
            "save_to_file" -> savedFile(json, arguments)
            "remind_at", "schedule_daily", "cancel_schedule" -> when {
                json?.has("error") == true || json?.opt("ok") == false -> Verdict(false, "the schedule tool reported a failure")
                ScheduleReceipt.matches(tool, json, arguments) -> ok("matching local schedule state confirmed; device delivery not verified")
                arguments == null && ScheduleReceipt.hasLocalState(tool, json) ->
                    Verdict(Status.EXECUTED, "local schedule recorded; requested arguments and delivery not independently verified")
                else -> Verdict(Status.UNCONFIRMED, "the requested schedule change was not confirmed on disk")
            }
            // The memory store returns the new entry id only after writing it; its refusals carry status "error".
            "remember" -> when {
                json != null && contradictsSuccess(json) -> Verdict(false, "memory not saved")
                json?.opt("status") == "saved" && nonblankString(json.opt("id")) -> ok("memory entry stored")
                json?.opt("status") == "error" -> Verdict(false, "memory not saved: " + json.optString("reason").take(80))
                else -> Verdict(Status.EXECUTED, "ran without an error; no stored entry id")
            }
            "watch_start", "watch_stop" -> when {
                json?.opt("ok") == false -> Verdict(false, "nothing was changed in the list of watches")
                json?.opt("ok") != true || json.opt("operation") != tool || json.opt("on") != (tool == "watch_start") -> Verdict(Status.UNCONFIRMED, "the watch was not confirmed on the phone")
                else -> ok("read back from the phone's list; no look has been made yet")
            }
            "forecast_make", "forecast_settle", "person_page_write", "model_use" -> if (json?.opt("ok") == true) ok("kept on the phone") else Verdict(false, "not kept")
            "photos_move" -> photoMove(json, arguments)
            "photos_copy", "photos_trash", "photos_restore" -> photoBatch(tool, json, arguments)
            "photos_edit" -> photoEdit(json, arguments)
            "project_update" -> projectUpdate(json, arguments)
            "edit_document" -> org.ecangi.agent.iaaa.documents.DocumentProof.verdict(json)
            "create_document" -> org.ecangi.agent.iaaa.documents.DocumentProof.verdict(json, arguments?.opt("format") as? String)
            else -> when {
                json?.optBoolean("ok", true) == false || json?.has("error") == true -> Verdict(false, json!!.optString("error").ifBlank { "the tool said it failed" })
                partial(json) != null -> Verdict(Status.PARTIAL, partial(json)!!)
                // Receiving an answer is not proof (an app opened for him, a tap done): reported as done, unverified.
                else -> Verdict(Status.EXECUTED, "ran without an error; no independent proof of the result")
            }
        }
    }

    private fun contradictsSuccess(receipt: JSONObject): Boolean =
        !receipt.isNull("error") || receipt.has("ok") && receipt.opt("ok") != true ||
            receipt.has("success") && receipt.opt("success") != true || receipt.opt("status") == "error"

    /** Verify only the authenticated local journal read-back, not an improvement or changed settings. */
    private fun labJournal(json: JSONObject?, arguments: JSONObject?): Verdict {
        val anchor = json?.opt("anchor") as? String
        val valid = json != null && json.opt("ok") == true && json.opt("readBack") == true &&
            json.opt("applied") == false && json.opt("scope") == "SYNTHETIC_OFFLINE_ONLY" &&
            json.opt("status") in setOf("PROPOSED", "REJECTED") &&
            anchor?.matches(Regex("[a-f0-9]{64}")) == true && (arguments == null || arguments.length() == 0)
        return if (valid) ok("Synthetic lab journal was read back; no setting was applied.")
            else Verdict(Status.UNCONFIRMED, "Synthetic lab journal read-back not verified; no setting is accepted.")
    }

    private fun nonblankString(value: Any?): Boolean =
        value is String && value.isNotBlank() && value != "null"

    private fun wholeNumber(value: Any?): Long? = when (value) {
        is Int -> value.toLong()
        is Long -> value
        else -> null
    }

    private fun finiteNumber(value: Any?): Boolean = when (value) {
        is Number -> value.toDouble().isFinite()
        is String -> value.toDoubleOrNull()?.isFinite() == true
        else -> false
    }

    private fun webUrl(value: Any?): Boolean = if (value !is String) false else runCatching {
        val url = java.net.URI(value)
        url.scheme?.lowercase(java.util.Locale.ROOT) in setOf("http", "https") &&
            !url.rawAuthority.isNullOrBlank() && url.rawUserInfo == null
    }.getOrDefault(false)

    private fun validSearch(json: JSONObject?): Boolean {
        if (json == null || contradictsSuccess(json)) return false
        val rows = json.optJSONArray("results") ?: return false
        return rows.length() > 0 && (0 until rows.length()).all { n ->
            val row = rows.optJSONObject(n)
            row != null && !contradictsSuccess(row) && webUrl(row.opt("url"))
        }
    }

    private fun validPage(json: JSONObject?): Boolean = json != null && !contradictsSuccess(json) &&
        nonblankString(json.opt("sourceId")) && nonblankString(json.opt("text")) &&
        (!json.has("httpCode") || wholeNumber(json.opt("httpCode")) in 200L..299L) &&
        (!json.has("url") || webUrl(json.opt("url")))

    private fun savedFile(receipt: JSONObject?, arguments: JSONObject?): Verdict {
        if (!confirmedFileReceipt(receipt))
            return Verdict(false, "no confirmation that the file was saved and read back")
        val proof = checkNotNull(receipt)
        val name = proof.opt("filename") as? String
        return arguments?.let { requestedFile(proof, it, name) } ?: when {
            name?.endsWith(".pdf") == true -> Verdict(Status.EXECUTED, "PDF structure read back; contents not verified")
            arguments == null && (name ?: proof.optString("name")).endsWith(".txt") ->
                ok("text read-back reported; original goal not independently checked")
            else -> Verdict(Status.EXECUTED, "file read-back reported; original goal not independently verified")
        }
    }

    private fun confirmedFileReceipt(receipt: JSONObject?): Boolean = receipt != null &&
        !contradictsSuccess(receipt) && receipt.opt("saved") == true && receipt.opt("readBack") == true &&
        wholeNumber(receipt.opt("bytes")) != null && org.ecangi.agent.iaaa.FileWriteProof.sized(receipt)

    private fun requestedFile(receipt: JSONObject, arguments: JSONObject, name: String?): Verdict? {
        val expected = arguments.opt("filename") as? String
        if (expected == null || name != expected)
            return Verdict(Status.UNCONFIRMED, "read-back does not match the requested filename")
        return if (!name.endsWith(".txt")) null else {
            val content = (arguments.opt("content") as? String)?.toByteArray(Charsets.UTF_8)
            if (content == null || wholeNumber(receipt.opt("bytes")) != content.size.toLong() ||
                receipt.opt("content_sha256") != org.ecangi.agent.iaaa.FileWriteProof.digest(content))
                Verdict(Status.UNCONFIRMED, "read-back does not match the requested file contents")
            else ok("requested file name and contents matched")
        }
    }

    private fun photoMove(json: JSONObject?, arguments: JSONObject?): Verdict {
        val receipt = json ?: return Verdict(Status.UNCONFIRMED, "no per-item destination readback")
        if (receipt.has("error") || receipt.opt("ok") == false)
            return Verdict(false, "the move tool reported an error")
        val result = PhotoMoveReceipt.parse(receipt)
            ?: return Verdict(Status.UNCONFIRMED, "no per-item destination readback")
        if (arguments != null && !matchesPhotoMove(arguments, receipt, result.requested))
            return Verdict(Status.UNCONFIRMED, "read-back does not match the requested photos and destination")
        val checked = result.moved + result.alreadyThere
        return when {
            checked == result.requested && arguments != null -> ok("all requested photo locations read back in the named destination")
            checked == result.requested -> Verdict(Status.EXECUTED, "destination read-back reported; the original photo request was not independently matched")
            checked > 0 -> Verdict(Status.PARTIAL, "only $checked of ${result.requested} confirmed in destination")
            else -> Verdict(Status.UNCONFIRMED, "destination is not confirmed")
        }
    }

    private fun matchesPhotoMove(arguments: JSONObject, receipt: JSONObject, requested: Int): Boolean {
        val request = PhotoMoveReceipt.request(arguments) ?: return false
        return request.ids.size == requested && request.album == receipt.opt("album") &&
            request.identity == receipt.opt("requested_ids_sha256")
    }

    private fun photoBatch(tool: String, json: JSONObject?, arguments: JSONObject?): Verdict {
        fun unknown() = Verdict(Status.UNCONFIRMED, "Photo readback is missing or does not match the requested items")
        val receipt = json ?: return unknown()
        if (receipt.has("error") || receipt.opt("ok") == false) return Verdict(false, "Photo operation refused or failed")
        val items = receipt.optJSONArray("items") ?: return unknown()
        val max = if (tool == "photos_copy") 200 else 500
        val count = (receipt.opt("requested") as? Int)?.takeIf { it in 1..max } ?: return unknown()
        if (count != items.length()) return unknown()
        val ids = mutableSetOf<Long>()
        val created = mutableSetOf<Long>()
        var verified = 0
        for (i in 0 until count) {
            val item = items.optJSONObject(i) ?: return unknown()
            val id = org.ecangi.agent.iaaa.photos.PhotoTools.exactId(item.opt("id")) ?: return unknown()
            if (!ids.add(id)) return unknown()
            when (item.optString("status")) {
                "VERIFIED" -> {
                    if (tool == "photos_copy") {
                        val newId = org.ecangi.agent.iaaa.photos.PhotoTools.exactId(item.opt("new_id")) ?: return unknown()
                        if (!created.add(newId)) return unknown()
                    }
                    verified++
                }
                "UNCHANGED", "UNCONFIRMED" -> Unit
                else -> return unknown()
            }
        }
        if (created.any { it in ids }) return unknown()
        val field = when (tool) { "photos_copy" -> "copied"; "photos_trash" -> "trashed"; else -> "restored" }
        if (receipt.opt(field) != verified) return unknown()
        if (arguments != null) {
            val requested = runCatching { org.ecangi.agent.iaaa.photos.PhotoTools.ids(arguments, max) }.getOrNull()
                ?: return unknown()
            if (requested.toSet() != ids) return unknown()
            if (tool == "photos_copy" &&
                org.ecangi.agent.iaaa.photos.PhotoLogic.safeAlbum(arguments.optString("album")) != receipt.opt("album"))
                return unknown()
        }
        return when {
            verified == count && arguments != null -> ok("All requested photo items read back")
            verified == count -> Verdict(Status.EXECUTED, "Photo readback reported; original request not independently matched")
            verified > 0 -> Verdict(Status.PARTIAL, "Only $verified of $count photo items confirmed")
            else -> unknown()
        }
    }

    private fun photoEdit(json: JSONObject?, arguments: JSONObject?): Verdict {
        if (json?.has("error") == true) return Verdict(false, "Photo edit failed")
        val sourceId = org.ecangi.agent.iaaa.photos.PhotoTools.exactId(json?.opt("source_id"))
        val newId = org.ecangi.agent.iaaa.photos.PhotoTools.exactId(json?.opt("new_id"))
        if (json == null || json.opt("readback") != true || sourceId == null || newId == null || sourceId == newId)
            return Verdict(Status.UNCONFIRMED, "Edited copy readback not established")
        if (arguments != null && org.ecangi.agent.iaaa.photos.PhotoTools.exactId(arguments.opt("id")) != sourceId)
            return Verdict(Status.UNCONFIRMED, "Edited copy does not match the requested source")
        if (json.optBoolean("resolution_reduced_for_memory"))
            return Verdict(Status.PARTIAL, "Edited copy saved; memory budget reduced resolution")
        return Verdict(Status.EXECUTED, "Edited copy read back; requested transformations need visual verification")
    }

    private fun ok(why: String) = Verdict(true, why)

    /** "N of M" when the tool says it did fewer items than it was asked to do. */
    private fun partial(j: JSONObject?): String? {
        if (j == null || !j.has("requested")) return null
        val asked = j.optInt("requested"); val done = listOf("copied", "moved", "trashed", "restored").maxOf { j.optInt(it) }
        return if (done in 1 until asked) "only $done of $asked done" else null
    }

    /** A project receipt names the project, not the persisted mutation or its independent readback. */
    private fun projectUpdate(receipt: JSONObject?, arguments: JSONObject?): Verdict {
        if (receipt == null || contradictsSuccess(receipt))
            return Verdict(Status.UNCONFIRMED, "project result not confirmed")
        val op = arguments?.opt("op") as? String
        val created = receipt.opt("created")
        val updated = receipt.opt("project")
        val reported = when {
            (op == null || op == "create") && nonblankString(created) -> created as String
            op != "create" && receipt.opt("ok") == true && nonblankString(updated) -> updated as String
            else -> return Verdict(Status.UNCONFIRMED, "project result not confirmed")
        }
        val requested = arguments?.opt("name") as? String
        if (requested != null && !requested.startsWith("project:") && !reported.equals(requested.trim(), true))
            return Verdict(Status.UNCONFIRMED, "the receipt does not name the requested project exactly")
        return Verdict(Status.EXECUTED, "project tool reported success; the actual mutation was not independently verified")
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
            val note = when (s.state) { ExecutionStore.StepState.EXECUTED -> " " + tr("(تمّ دون تحقق مستقل)")
                ExecutionStore.StepState.PARTIAL -> " " + tr("(تمّ جزئياً فقط: %s)", s.output.take(60))
                ExecutionStore.StepState.OUTCOME_UNKNOWN -> " " + tr("(انقطع أثناء التنفيذ: تحقّق إن حصل)"); else -> "" }
            appendLine("$mark ${i + 1}. ${s.title}$note")
        }
    }.trim()
}
