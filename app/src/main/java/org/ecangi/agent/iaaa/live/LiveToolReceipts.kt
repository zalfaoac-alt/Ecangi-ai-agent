package org.ecangi.agent.iaaa.live

import org.json.JSONObject
import org.ecangi.agent.iaaa.photos.PhotoMoveReceipt
import org.json.JSONTokener
import java.net.URI
import java.util.Locale

/** Only bounded, local presentation data; not a second copy of arguments, content or tool output. */
internal data class LiveReceiptTarget(val name: String? = null, val format: String? = null, val count: Int? = null,
    val identity: String? = null)

internal object LiveToolReceipts {
    private val safeLeaf = Regex("[\\p{L}\\p{N}][\\p{L}\\p{M}\\p{N} ._-]{0,84}")
    private val OFFICE_READ_BACK = Regex("Office: [1-9][0-9]{0,3} XML parts (?:parsed|independently verified)|" +
        "PowerPoint: [1-9][0-9]? slides independently verified")
    private val formats = setOf("csv", "json", "md", "html", "docx", "xlsx", "pptx", "pdf")
    private val uuid = Regex("[a-fA-F0-9]{8}(?:-[a-fA-F0-9]{4}){3}-[a-fA-F0-9]{12}")
    private val dnsLabel = Regex("[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?")
    private val maximumDocumentBytes = 20L * 1024 * 1024

    data class Decision(val phase: LivePhase, val evidence: LiveEvidence? = null, val reason: LiveReason? = null)

    fun target(tool: LiveTool, args: JSONObject?): LiveReceiptTarget? = when (tool) {
        LiveTool.SAVE_FILE, LiveTool.READ_FILE -> args?.string("filename")
            ?.takeIf(org.ecangi.agent.iaaa.SavedOutputName::isValid)?.let { LiveReceiptTarget(name = it) }
        LiveTool.READ_DOCUMENT -> args?.string("filename")?.trim()?.let(::documentReadLeaf)
            ?.let { LiveReceiptTarget(name = it) }
        LiveTool.CREATE_DOCUMENT -> args?.string("format")?.takeIf(formats::contains)?.let {
            LiveReceiptTarget(format = it) }
        LiveTool.EDIT_DOCUMENT -> args?.string("file")?.substringAfterLast('.')?.lowercase()?.takeIf(formats::contains)
            ?.let { LiveReceiptTarget(format = it) }
        LiveTool.READ_WEB_PAGE -> null
        LiveTool.MOVE_PHOTOS -> PhotoMoveReceipt.request(args)?.let {
            LiveReceiptTarget(name = it.album, count = it.ids.size, identity = it.identity)
        }
    }

    fun classify(tool: LiveTool, started: Boolean, target: LiveReceiptTarget?, transportSuccess: Boolean,
        raw: String): Decision {
        if (!transportSuccess) return when (raw) {
            "APPROVAL_REQUIRED_OR_DENIED", "DENIED_BY_OWNER", "URL_NOT_FROM_SEARCH_OR_USER_DENIED" ->
                Decision(LivePhase.BLOCKED, reason = LiveReason.APPROVAL_NOT_GRANTED)
            "WAITS_FOR_OWNER" -> Decision(LivePhase.BLOCKED, reason = LiveReason.APPROVAL_NOT_GRANTED)
            "APPROVAL_PREVIEW_TOO_LARGE" -> Decision(LivePhase.BLOCKED, reason = LiveReason.APPROVAL_PREVIEW_TOO_LARGE)
            "OUTSIDE_EVIDENCE_SCOPE", "OWNER_WANTS_A_PLAN_ONLY" ->
                Decision(LivePhase.BLOCKED, reason = LiveReason.OUTSIDE_SCOPE)
            "FORBIDDEN", "MODULE_DISABLED", "UNKNOWN_TOOL", "FINANCIAL_ACTIONS_DISABLED", "OWNER_ABSOLUTE_BAN" ->
                Decision(LivePhase.BLOCKED, reason = LiveReason.TOOL_UNAVAILABLE)
            "INVALID_ARGUMENT_JSON" -> Decision(LivePhase.FAILED, reason = LiveReason.INVALID_INPUT)
            else -> if (started && tool.writes) Decision(LivePhase.UNVERIFIED, reason = LiveReason.OUTCOME_UNKNOWN)
                else Decision(LivePhase.FAILED, reason = LiveReason.TOOL_ERROR)
        }
        if (!started) return missing()
        val receipt = parse(raw, tool) ?: return missing()
        val gateCode = receipt.optJSONObject("error")?.string("code")
        if (gateCode == "PERMISSION_DENIED" || gateCode == "STOPPED_BY_OWNER" || gateCode == "NEEDS_OWNER") {
            return Decision(LivePhase.BLOCKED, reason = if (gateCode == "STOPPED_BY_OWNER") LiveReason.CANCELLED
                else LiveReason.TOOL_UNAVAILABLE)
        }
        if (tool == LiveTool.MOVE_PHOTOS && gateCode == "NOT_APPROVED")
            return Decision(LivePhase.BLOCKED, reason = LiveReason.APPROVAL_NOT_GRANTED)
        if (receipt.opt("ok") == false || receipt.has("error")) return Decision(
            LivePhase.FAILED, reason = LiveReason.TOOL_ERROR)
        return when (tool) {
            LiveTool.SAVE_FILE -> saved(receipt, target)
            LiveTool.CREATE_DOCUMENT, LiveTool.EDIT_DOCUMENT -> created(receipt, target)
            LiveTool.READ_FILE -> read(receipt, target)
            LiveTool.READ_DOCUMENT -> extracted(receipt, target)
            LiveTool.READ_WEB_PAGE -> web(receipt)
            LiveTool.MOVE_PHOTOS -> photosMoved(receipt, target)
        }
    }

    private fun saved(receipt: JSONObject, target: LiveReceiptTarget?): Decision {
        if (receipt.opt("saved") == false) return failed()
        val bytes = receipt.count("bytes", 256_000L * 32)
            ?.takeIf { org.ecangi.agent.iaaa.FileWriteProof.sized(receipt) } ?: return missing()
        if (receipt.opt("saved") != true || receipt.opt("readBack") != true) return missing()
        val rawName = receipt.string("filename") ?: return missing()
        val name = leaf(rawName) ?: return missing()
        if (target?.name != name) return missing()
        return when {
            name.endsWith(".txt") && bytes <= 256_000 -> Decision(LivePhase.VERIFIED,
                LiveEvidence(LiveEvidenceKind.TEXT_READ_BACK, bytes = bytes, displayName = name))
            name.endsWith(".pdf") -> Decision(LivePhase.OBSERVED,
                LiveEvidence(LiveEvidenceKind.PDF_STRUCTURE, bytes = bytes, displayName = name))
            else -> missing()
        }
    }

    private fun created(receipt: JSONObject, target: LiveReceiptTarget?): Decision {
        if (receipt.opt("saved") == false) return failed()
        if (receipt.has("receipt") || receipt.has("content_verified")) {
            val proof = org.ecangi.agent.iaaa.documents.DocumentProof.parse(receipt) ?: return missing()
            if (target?.format != proof.format) return missing()
            val verdict = org.ecangi.agent.iaaa.documents.DocumentProof.verdict(receipt, target.format)
            val kind = when (proof.format) {
                "pdf" -> LiveEvidenceKind.PDF_STRUCTURE
                "md", "html" -> LiveEvidenceKind.TEXT_READ_BACK
                else -> LiveEvidenceKind.DOCUMENT_STRUCTURE
            }
            val evidence = LiveEvidence(kind, bytes = proof.bytes, displayName = proof.name,
                contentVerified = proof.contentVerified)
            return when (verdict.status) {
                org.ecangi.agent.iaaa.execution.StepVerifier.Status.VERIFIED -> Decision(LivePhase.VERIFIED, evidence)
                org.ecangi.agent.iaaa.execution.StepVerifier.Status.FAILED -> failed()
                else -> Decision(LivePhase.UNVERIFIED, evidence, LiveReason.RECEIPT_MISSING)
            }
        }
        val bytes = receipt.count("bytes", maximumDocumentBytes)?.takeIf { it > 0 } ?: return missing()
        if (receipt.opt("saved") != true || receipt.opt("verified") != true) return missing()
        val path = receipt.string("file") ?: return missing()
        val name = leaf(path.removePrefix("created/"))?.takeIf { path == "created/$it" } ?: return missing()
        val format = name.substringAfterLast('.', "")
        if (format !in formats || target?.format != format) return missing()
        val checks = receipt.optJSONArray("checks") ?: return missing()
        val first = checks.opt(0) as? String ?: return missing()
        val kind = when (format) {
            "md", "html" -> if (checks.length() == 1 &&
                first == "UTF-8 text read back") LiveEvidenceKind.TEXT_READ_BACK else return missing()
            "pdf" -> if (checks.length() == 2 && first == "PDF header" &&
                (checks.opt(1) as? String)?.matches(Regex("PDF: [1-9][0-9]{0,6} pages")) == true)
                LiveEvidenceKind.PDF_STRUCTURE else return missing()
            "csv" -> if (checks.length() == 1 && first.matches(Regex("CSV: [0-9]{1,7} rows")))
                LiveEvidenceKind.DOCUMENT_STRUCTURE else return missing()
            "json" -> if (checks.length() == 1 && first == "JSON parsed") LiveEvidenceKind.DOCUMENT_STRUCTURE else
                return missing()
            "docx", "xlsx", "pptx" -> if (checks.length() == 2 && first == "Office ZIP opened" &&
                (checks.opt(1) as? String)?.matches(OFFICE_READ_BACK) == true)
                LiveEvidenceKind.DOCUMENT_STRUCTURE else return missing()
            else -> return missing()
        }
        return Decision(if (kind == LiveEvidenceKind.TEXT_READ_BACK) LivePhase.VERIFIED else LivePhase.OBSERVED,
            LiveEvidence(kind, bytes = bytes, displayName = name))
    }

    private fun read(receipt: JSONObject, target: LiveReceiptTarget?): Decision {
        if (receipt.string("status") == "error") return failed()
        val name = receipt.string("filename")?.takeIf(org.ecangi.agent.iaaa.SavedOutputName::isValid) ?:
            return missing()
        if (target?.name != null && target.name != name) return missing()
        if (name.endsWith(".pdf")) {
            if (target?.name != name || receipt.string("status") != "ok" ||
                receipt.string("format") != "pdf") return missing()
            val bytes = receipt.count("size", maximumDocumentBytes)?.takeIf { it > 0 } ?: return missing()
            val text = receipt.string("content")?.takeIf { it.isNotBlank() && it.length <= 100_000 } ?: return missing()
            val coverage = receipt.optJSONObject("coverage") ?: return missing()
            val total = coverage.count("total_pages", Int.MAX_VALUE.toLong())?.takeIf { it > 0 } ?: return missing()
            val pages = coverage.optJSONArray("text_pages") ?: return missing()
            if (pages.length() !in 1..50 || (0 until pages.length()).any { i ->
                    val n = pages.opt(i)
                    n !is Int || n.toLong() !in 1..minOf(50L, total)
                } || coverage.opt("text_truncated") !is Boolean || coverage.optJSONArray("unread_pages") == null ||
                coverage.optJSONArray("ocr_pages")?.length() != 0) return missing()
            return Decision(LivePhase.OBSERVED, LiveEvidence(LiveEvidenceKind.DOCUMENT_EXTRACTED,
                bytes = bytes, textCharacters = text.length, displayName = name))
        }
        val text = receipt.string("content")?.takeIf { it.length <= 256_000 } ?: return missing()
        return Decision(LivePhase.OBSERVED, LiveEvidence(LiveEvidenceKind.LOCAL_TEXT_READ,
            textCharacters = text.length, displayName = target?.name))
    }

    private fun extracted(receipt: JSONObject, target: LiveReceiptTarget?): Decision {
        if (receipt.string("status") == "error") return failed()
        if (receipt.string("status") != "ok") return missing()
        val returnedName = receipt.string("filename")?.let(::documentReadLeaf)
        if (target?.name != null && target.name != returnedName) return missing()
        val bytes = receipt.count("size", maximumDocumentBytes) ?: return missing()
        val text = receipt.string("text")?.takeIf { it.length <= 100_000 } ?: return missing()
        return if (text.isNotBlank()) Decision(LivePhase.OBSERVED, LiveEvidence(LiveEvidenceKind.DOCUMENT_EXTRACTED,
            bytes = bytes, textCharacters = text.length, displayName = target?.name)) else missing()
    }

    private fun web(receipt: JSONObject): Decision {
        val status = receipt.count("httpCode", 599)?.toInt()?.takeIf { it >= 100 }
        if (receipt.opt("success") == false) {
            val reason = when {
                status == 401 || status == 403 -> LiveReason.WEB_ACCESS_DENIED
                status == 408 || status == 504 || receipt.string("failureReason") == "SocketTimeoutException" ->
                    LiveReason.WEB_TIMEOUT
                else -> LiveReason.WEB_UNAVAILABLE
            }
            return Decision(LivePhase.FAILED, reason = reason)
        }
        if (receipt.opt("success") != true || (status == null || status !in 200..299) ||
            receipt.string("verification") != "PUBLIC_PAGE_UNTRUSTED" ||
            receipt.string("sourceId")?.matches(uuid) != true) return missing()
        val text = receipt.string("text")?.takeIf { it.isNotBlank() && it.length <= 24_000 } ?: return missing()
        val truncated = receipt.opt("truncated") as? Boolean ?: return missing()
        val kind = if (truncated) LiveEvidenceKind.WEB_PARTIAL else LiveEvidenceKind.WEB_TEXT_RETRIEVED
        // The Exa adapter formats an indexed extract like a web source. Its 200 is not
        // a status from the publisher and must never be shown as one.
        val fromIndex = receipt.string("extractor") == "exa"
        return Decision(LivePhase.OBSERVED, LiveEvidence(kind, textCharacters = text.length,
            httpStatus = status.takeUnless { fromIndex }, webHost = receipt.string("url")?.let(::publicHost),
            webViaIndex = fromIndex))
    }

    private fun publicHost(url: String): String? {
        if (url.length !in 12..1900) return null
        val parsed = runCatching { URI(url) }.getOrNull() ?: return null
        if (parsed.scheme?.lowercase(Locale.ROOT) !in setOf("http", "https") || parsed.rawUserInfo != null) return null
        val host = parsed.host?.lowercase(Locale.ROOT)?.removeSuffix(".") ?: return null
        val labels = host.split('.')
        return host.takeIf {
            it.length <= 120 && labels.size >= 2 && labels.all(dnsLabel::matches) &&
                labels.last().any { ch -> ch in 'a'..'z' } &&
                labels.last() !in setOf("localhost", "local", "internal", "home", "lan", "onion")
        }
    }

    private fun photosMoved(receipt: JSONObject, target: LiveReceiptTarget?): Decision {
        val batch = PhotoMoveReceipt.parse(receipt) ?: return missing()
        val expected = target ?: return missing()
        if (expected.count != batch.requested || expected.name != receipt.string("album") ||
            expected.identity == null || expected.identity != receipt.string("requested_ids_sha256")) return missing()
        if (batch.moved + batch.alreadyThere == 0)
            return Decision(LivePhase.UNVERIFIED, reason = LiveReason.OUTCOME_UNKNOWN)
        val evidence = LiveEvidence(LiveEvidenceKind.PHOTO_DESTINATION, movedItems = batch.moved,
            alreadyInDestination = batch.alreadyThere, requestedItems = batch.requested,
            displayName = expected.name?.let(::leaf))
        return if (batch.unconfirmed == 0) Decision(LivePhase.VERIFIED, evidence)
            else Decision(LivePhase.OBSERVED, evidence, LiveReason.OUTCOME_UNKNOWN)
    }

    private fun parse(input: String, tool: LiveTool): JSONObject? {
        val limit = when (tool) {
            LiveTool.READ_FILE -> 1_537_000
            LiveTool.READ_DOCUMENT -> 610_000
            LiveTool.READ_WEB_PAGE -> 150_000
            else -> 5_000
        }
        if (input.length !in 2..limit || !input.startsWith('{')) return null
        return runCatching {
            val tokenizer = JSONTokener(input)
            (tokenizer.nextValue() as? JSONObject)?.takeIf { tokenizer.nextClean() == '\u0000' }
        }.getOrNull()
    }

    private fun leaf(value: String): String? =
        value.takeIf { safeLeaf.matches(it) && ".." !in it && !it.endsWith('.') && !it.endsWith(' ') }

    private fun documentReadLeaf(value: String): String? {
        // Existing tool can use a private subfolder; the workspace can show only the matching leaf.
        if (value.startsWith('/') || '\\' in value || ".." in value) return null
        return leaf(value.substringAfterLast('/'))
    }

    private fun JSONObject.string(key: String): String? = opt(key) as? String
    private fun JSONObject.count(key: String, maximum: Long): Long? =
        when (val value = opt(key)) {
            is Int -> value.toLong().takeIf { it in 0..maximum }
            is Long -> value.takeIf { it in 0..maximum }
            else -> null
        }

    private fun missing() = Decision(LivePhase.UNVERIFIED, reason = LiveReason.RECEIPT_MISSING)
    private fun failed() = Decision(LivePhase.FAILED, reason = LiveReason.TOOL_ERROR)
}
