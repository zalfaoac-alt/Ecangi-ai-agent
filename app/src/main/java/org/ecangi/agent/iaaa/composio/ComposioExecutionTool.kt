package org.ecangi.agent.iaaa.composio

import android.content.Context
import java.io.File
import java.util.Locale
import java.util.UUID
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.runInterruptible
import org.ecangi.agent.cleanv2.SessionToolApproval
import org.ecangi.agent.iaaa.NativeTool
import org.ecangi.agent.iaaa.ToolAuthorization
import org.ecangi.agent.iaaa.ToolDefinition
import org.ecangi.agent.iaaa.deepmemory.SecureJson
import org.ecangi.agent.iaaa.phone.PhoneIntents
import org.ecangi.agent.iaaa.screen.ScreenPolicy
import org.ecangi.agent.iaaa.selfcheck.SelfCheckBoundary
import org.ecangi.agent.iaaa.spend.SpendMeter
import org.json.JSONArray
import org.json.JSONObject

/** Created by the foreground orchestrator, never reconstructed from model arguments. */
internal class ComposioRun(val authorization: ToolAuthorization) : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<ComposioRun>
    private val dispatched = mutableSetOf<String>()
    private val links = mutableSetOf<String>()
    @Synchronized fun reserveLink(toolkit: String): Boolean =
        links.add(toolkit.lowercase(Locale.ROOT))
    var unresolved = false
        private set
    @Synchronized fun reserve(slug: String, args: JSONObject): Boolean =
        !unresolved && dispatched.add(slug + ":" + canonical(args))

    fun markUnresolved() { unresolved = true }
    private val found = linkedSetOf<String>()
    /** Tool slugs composio_search returned in this turn: offered back when the model names one that does not exist. */
    @Synchronized fun discovered(slugs: List<String>) { found += slugs.take(40) }
    @Synchronized fun discovered(): List<String> = found.toList().take(20)
    private fun canonical(x: Any?): String = when (x) {
        is JSONObject -> x.keys().asSequence().sorted().joinToString(",", "{",
            "}") { JSONObject.quote(it) + ":" + canonical(x.opt(it)) }
        is JSONArray -> (0 until x.length()).joinToString(",", "[", "]") { canonical(x.opt(it)) }
        is String -> JSONObject.quote(x)
        else -> x.toString()
    }
}

internal class ComposioExecutionTool(
    private val clientSource: () -> ComposioClient, private val root: File,
    private val previewLanguage: () -> String = { Locale.getDefault().language },
    private val spend: org.ecangi.agent.iaaa.spend.SpendMeter.Store? = null,
    private val stopped: () -> Boolean = ScreenPolicy.stopped::get,
    private val attachmentFiles: GmailAttachmentFiles? = null
) : NativeTool {
    constructor(keys: ComposioKey, context: Context) : this(keys::client, context.noBackupFilesDir,
        { context.resources.configuration.locales[0].language }, org.ecangi.agent.iaaa.spend.SpendMeter.Store(context),
        attachmentFiles = GmailAttachmentFiles.forApp(context))
    private fun auditBlocked(review: ComposioClient.Reviewed, sole: String?, slug: String): Boolean =
        notReadOnlyGmail(review) || sole == null || slug !in setOf(GmailReadSummary.SLUG, GmailReadSummary.MESSAGE_SLUG)

    private fun notReadOnlyGmail(review: ComposioClient.Reviewed): Boolean = review.toolkit != "gmail" ||
        review.tier != ComposioGate.Tier.READ_ONLY || review.showsChargeWarning

    override val definition = ToolDefinition(NAME, "Run an external app tool for the present owner. " +
        "Use the discovered tool slug and exact arguments. Eagle handles account choice, charges and approval.",
        JSONObject("""{"type":"object","properties":{"tool_slug":{"type":"string"},"arguments":{"type":"object"}},"required":["tool_slug","arguments"],"additionalProperties":false}"""))
    override suspend fun execute(arguments: JSONObject): String {
        val ctx = coroutineContext
        val turn = ctx[ComposioRun] ?: return refused("PERMISSION_DENIED")
        val auditSession = ctx[SelfCheckBoundary.Key]
        val paid = auditSession?.let { it.paid ?: return refused(SelfCheckBoundary.BLOCKED) }
        val approval = turn.authorization as? SessionToolApproval ?: return refused("PERMISSION_DENIED")
        if (ctx[PhoneIntents.UnattendedKey] != null || ctx[PhoneIntents.Owner]?.text.isNullOrBlank() ||
            stopped() || turn.unresolved) return refused("PERMISSION_DENIED")
        val slug = (arguments.opt("tool_slug") as? String)?.takeIf(ComposioClient::id)
            ?: return refused("INVALID_ARGUMENT")
        val argsText = arguments.optJSONObject("arguments")?.toString()?.takeIf { it.length <= 8_000 }
            ?: return refused("INVALID_ARGUMENT")
        if (arguments.length() != 2 || slug.startsWith("COMPOSIO_", true)) return refused("INVALID_ARGUMENT")
        val args = JSONObject(argsText)
        val duplicateKey = slug + ":" + ComposioKey.scope(argsText)
        val download = if (slug == GmailAttachmentRequest.SLUG) GmailAttachmentRequest.parse(args)
            ?: return refused("ATTACHMENT_SAFE_REQUEST_REQUIRED") else null
        val source = args.opt("attachment_filename") as? String
        if (args.has("attachment_filename") && (slug != GmailWriteIntent.REPLY_SLUG || source == null ||
                GmailWriteIntent.map(org.ecangi.agent.iaaa.NativeToolCall("attachment", GmailWriteIntent.REPLY,
                    argsText)) == null))
            return refused("INVALID_ATTACHMENT_REPLY")
        if (slug in setOf(GmailWriteIntent.REPLY_SLUG, GmailWriteIntent.SEND_SLUG) && args.has("attachment"))
            return refused("ATTACHMENT_SAFE_REQUEST_REQUIRED")
        val attaching = source != null || download != null
        if (attaching && (auditSession != null || attachmentFiles == null)) return refused("ATTACHMENT_UNAVAILABLE")
        var snapshot: GmailAttachmentFiles.Snapshot? = null
        var downloaded: ByteArray? = null
        var downloadMime = "application/octet-stream"
        var dispatched = false
        var app: String? = null
        var audit: File? = null
        var entry: JSONObject? = null
        return try {
            val client = runInterruptible(Dispatchers.IO) { clientSource() }
            val review = runInterruptible(Dispatchers.IO) { client.review(slug,
                allowSessionChanges = auditSession == null) }
            app = review.toolkit
            if (review.tier == ComposioGate.Tier.HUMAN_ONLY) return refused("OWNER_MUST_COMPLETE")
            val strict = review.tier == ComposioGate.Tier.STRICT // Gmail writes are forced STRICT by catalog review.
            if (attaching && (review.toolkit != "gmail" || !strict)) return refused("ATTACHMENT_REVIEW_UNSAFE")
            if (source != null) {
                if (!review.attachmentFields.containsAll(setOf("attachment", "thread_id", "recipient_email",
                    "message_body")))
                    return refused("ATTACHMENT_SCHEMA_UNAVAILABLE")
                snapshot = runInterruptible(Dispatchers.IO) { checkNotNull(attachmentFiles).snapshot(source) }
            }
            val accounts = review.accounts.map { it.id }
            val sole = accounts.singleOrNull()
            if (auditSession != null && auditBlocked(review, sole, slug)) return refused(SelfCheckBoundary.BLOCKED)
            val trustKey = sole?.let { grantKey(client, slug, it) }
            val remembered = !strict && trustKey != null && runInterruptible(Dispatchers.IO) {
                synchronized(GRANT_LOCK) { grants(root).opt(trustKey) == true }
            }
            val selected = if (sole != null && (review.tier == ComposioGate.Tier.READ_ONLY || remembered)) null
            else approval.confirmConnector(review.toolkit, preview(review, args) +
                (snapshot?.let { "\n\nApproved file snapshot; upload to Composio before send:\n" +
                    it.preview().toString(2) } ?: "") +
                (if (download?.operation == GmailAttachmentRequest.SAVE) "\n\nSave a new file to Downloads; never overwrite." else "") +
                (if (strict) GmailDuplicateGuard.warning(duplicateKey, System.currentTimeMillis(),
                    previewLanguage() == "ar") else ""),
                review.accounts.map { it.id to it.label }, strict, review.tier.canRemember)
                ?: return refused("DENIED_OR_TIMED_OUT")
            val account = ComposioGate.chooseAccount(accounts, selected?.account) ?: return refused("ACCOUNT_REQUIRED")
            val response = runInterruptible(Dispatchers.IO) {
                // Recheck the catalog, live owner key, chosen account and session after any wait for consent.
                if (clientSource() !== client || (selected != null && client.review(slug) != review))
                    return@runInterruptible refused("REVIEW_CHANGED")
                ctx.ensureActive()
                // Owner's budget for Composio reached: a tool that may charge is not sent (free reads still run).
                if (review.showsChargeWarning &&
                    spend?.status(org.ecangi.agent.iaaa.spend.SpendMeter.COMPOSIO)?.reached == true)
                    return@runInterruptible refused("BUDGET_REACHED")
                if (stopped() || !turn.reserve(slug, args))
                    return@runInterruptible refused("STOPPED_OR_REPEAT")
                if (auditSession == null) {
                    audit = File(root, "composio-action-log/" + UUID.randomUUID() + ".json")
                    entry = JSONObject().put("when_utc", java.time.Instant.now().toString()).put("ordered_by", "owner")
                        .put("app", review.toolkit).put("slug", slug).put("account", account)
                        .put("arguments_sha256", ComposioKey.scope(argsText)).put("result", "OUTCOME_UNKNOWN")
                    snapshot?.let { entry?.put("attachment_sha256", it.sha256) }
                    SecureJson.write(checkNotNull(audit), checkNotNull(entry).toString())
                }
                ctx.ensureActive()
                if (stopped()) return@runInterruptible refused("STOPPED")
                val active = {
                    ctx.ensureActive()
                    if (stopped() ||
                        clientSource() !== client) throw CancellationException("Attachment scope stopped or changed")
                }
                val scope = ComposioAttachmentTransport.Scope(active) { charge ->
                    charge?.let { c -> spend?.record(SpendMeter.COMPOSIO, java.time.Instant.now(), chargeMicros(c)) }
                }
                val part = download?.let { ComposioAttachmentTransport.resolve(client, review, account, it, scope) }
                downloaded = part?.inline
                if (part != null) downloadMime = part.mime
                val actualArgs = when {
                    part != null && part.inline == null -> part.providerArguments(checkNotNull(download).messageId,
                        review.attachmentFields)
                    snapshot != null -> JSONObject(argsText).apply {
                        remove("attachment_filename")
                        active()
                        zoned(slug, this)
                        put("attachment", client.stageReplyFile(checkNotNull(snapshot)))
                        active()
                        if (client.review(slug, allowSessionChanges = false) != review)
                            attachmentFail("ATTACHMENT_REVIEW_CHANGED")
                    }
                    else -> zoned(slug, JSONObject(argsText))
                }
                if (part != null || snapshot != null) active()
                val permit = paid?.beforeDispatch(SpendMeter.COMPOSIO)
                var measured: Long? = null
                val result = if (part?.inline != null) null else try {
                    dispatched = true
                    if (strict) GmailDuplicateGuard.record(duplicateKey, System.currentTimeMillis())
                    client.execute(review, account, actualArgs, allowSessionChanges = auditSession == null, mayRetry = {
                        ctx.ensureActive(); !stopped() && clientSource() === client
                    }).also { measured = chargeMicros(it.charge) }
                } catch (e: ComposioFailure) {
                    measured = chargeMicros(e.charge)
                    throw e
                } finally {
                    if (permit != null) paid.afterDispatch(permit, measured)
                }
                result?.charge?.let { c -> spend?.record(org.ecangi.agent.iaaa.spend.SpendMeter.COMPOSIO,
                    java.time.Instant.now(),
                    org.ecangi.agent.iaaa.spend.SpendMeter.reportedMicros(c.optString("amount", ""),
                        c.optString("currency", ""))) }
                val receipt = JSONObject().put("slug", slug).put("toolkit", review.toolkit)
                    .put("success", true).put("result_type", result?.resultType ?: "completed").put("instant_charge",
                        result?.charge)
                    .put("read_only",
                        download?.operation == GmailAttachmentRequest.READ || review.tier == ComposioGate.Tier.READ_ONLY)
                if (part != null) {
                    active()
                    if (downloaded == null) downloaded = client.downloadAttachment(result?.data, part)
                    receipt.put("attachment_operation", download?.operation)
                        .put("attachment_source", if (part.inline != null) "inline_message" else "provider_attachment")
                } else if (snapshot != null) receipt.put("attachment_uploaded", true)
                else result?.data?.let {
                    val data = (if (review.toolkit == "gmail")
                        GmailReadSummary.compact(slug, it) else null) ?: it
                    val limit = if (data === it) 6_000 else 18_000
                    if (data.toString().length <= limit) receipt.put("data", data)
                    else receipt.put("data_omitted", true)
                }
                if (auditSession == null) SecureJson.write(checkNotNull(audit), checkNotNull(entry).put("result",
                    if (part != null) "ATTACHMENT_FETCHED_LOCAL_PENDING" else result?.resultType ?: "OUTCOME_UNKNOWN")
                    .put("instant_charge", result?.charge).toString())
                if (selected?.remember == true && review.tier.canRemember && result?.charge == null)
                    runCatching { synchronized(GRANT_LOCK) {
                        SecureJson.write(grantsFile(root), grants(root).put(grantKey(client, slug, account),
                            true).toString())
                    } }
                receipt.toString()
            }
            if (download == null || downloaded == null) response else {
                val result = checkNotNull(attachmentFiles).complete(download, downloadMime,
                    checkNotNull(downloaded)) { stopped() || clientSource() !== client }
                if (audit != null) runInterruptible(Dispatchers.IO) {
                    SecureJson.write(checkNotNull(audit), checkNotNull(entry).put("result",
                        "ATTACHMENT_LOCAL_COMPLETED").toString())
                }
                JSONObject(response).put("data", result).toString()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: SpendMeter.BudgetReached) {
            refused("BUDGET_REACHED")
        } catch (e: GmailAttachmentFailure) {
            if (audit != null) runInterruptible(Dispatchers.IO) { runCatching {
                SecureJson.write(checkNotNull(audit), checkNotNull(entry).put("result", e.code).toString())
            } }
            JSONObject(refused(e.code)).put("slug", slug).put("toolkit", app).put("result_type", "failed").toString()
        } catch (e: ComposioFailure) {
            val status = e.outcome ?: if (dispatched && e.code in setOf(ComposioError.NETWORK, ComposioError.PROVIDER))
                "OUTCOME_UNKNOWN" else "blocked"
            if (status == "OUTCOME_UNKNOWN" || (dispatched && e.charge != null)) turn.markUnresolved()
            if (dispatched) e.charge?.let { c -> spend?.record(org.ecangi.agent.iaaa.spend.SpendMeter.COMPOSIO,
                java.time.Instant.now(),
                org.ecangi.agent.iaaa.spend.SpendMeter.reportedMicros(c.optString("amount", ""), c.optString("currency",
                    ""))) }
            if (audit != null) runInterruptible(Dispatchers.IO) { runCatching {
                SecureJson.write(checkNotNull(audit), checkNotNull(entry).put("result", status)
                    .put("instant_charge", e.charge).toString())
            } }
            // Live exam, Dec 11 2026: the model named tools that do not exist (GMAIL_LIST_MESSAGES) and then gave up.
            val known = if (!dispatched && e.code == ComposioError.NOT_FOUND) turn.discovered() else emptyList()
            JSONObject(refused(e.code.name)).put("slug", slug).put("toolkit", app).put("result_type", status)
                .put("instant_charge", e.charge).put("retry_after_seconds", e.retryAfterSeconds).apply {
                    if (known.isNotEmpty()) put("tool_does_not_exist_use_one_of", JSONArray(known))
                    else if (!dispatched && e.code == ComposioError.NOT_FOUND) put("hint",
                        "call composio_search first; use only a tool_slug it returns")
                }.toString()
        } catch (_: Exception) {
            if (dispatched) turn.markUnresolved()
            JSONObject(refused("PROVIDER")).put("result_type",
                if (dispatched) "OUTCOME_UNKNOWN" else "blocked").toString()
        } finally {
            snapshot?.bytes?.fill(0)
            downloaded?.fill(0)
        }
    }
    /** The reply tool quotes the original date; without the phone's zone it writes UTC. */
    private fun zoned(slug: String, args: JSONObject): JSONObject = args.apply {
        if (slug == GmailWriteIntent.REPLY_SLUG && !has("timezone")) put("timezone", java.time.ZoneId.systemDefault().id)
    }
    private fun chargeMicros(charge: JSONObject?): Long? = charge?.let {
        SpendMeter.reportedMicros(it.optString("amount"), it.optString("currency"))
    }
    private fun preview(review: ComposioClient.Reviewed, args: JSONObject): String {
        val arabic = previewLanguage() == "ar"
        fun localized(ar: String, en: String) = if (arabic) ar else en
        fun safe(value: String, multiline: Boolean = false) = buildString {
            var offset = 0
            while (offset < value.length) {
                val codePoint = value.codePointAt(offset)
                if (multiline && (codePoint == 10 || codePoint == 9)) appendCodePoint(codePoint)
                else if (Character.getType(codePoint) == Character.FORMAT.toInt() || Character.isISOControl(codePoint))
                    Character.toChars(codePoint).forEach { append("\\u%04x".format(Locale.ROOT, it.code)) }
                else appendCodePoint(codePoint)
                offset += Character.charCount(codePoint)
            }
        }
        val notice = when {
            review.showsChargeWarning -> localized("قد يترتب رسوم.", "This action may incur a charge.")
            review.tier == ComposioGate.Tier.READ_ONLY ->
                localized("يتطلب موافقتك لاختيار الحساب الذي سيُقرأ منه.", "Confirm which account may be read.")
            else -> localized("يتطلب موافقتك لأنه يغيّر شيئاً في حسابك.",
                "This requires your approval because it changes your account.")
        }
        val fields = args.keys().asSequence().sorted().joinToString("\n") { key ->
            safe(key) + ": " + safe(args.opt(key).toString(), multiline = true)
        }
        return listOf(
            localized("الإجراء:", "Action:") + " " + safe(review.action),
            localized("الأداة:", "Tool:") + " " + safe(review.slug),
            notice,
            fields.takeIf { it.isNotEmpty() }?.let { localized("التفاصيل:", "Details:") + "\n" + it }
        ).filterNotNull().joinToString("\n\n")
    }
    companion object {
        const val NAME = "composio_execute"
        private val GRANT_LOCK = Any()
        private fun refused(reason: String) = JSONObject().put("success", false)
            .put("error", JSONObject().put("code", reason)).toString()
        private fun grantsFile(root: File) = File(root, "composio-allow-always.json")
        private fun grants(root: File) = SecureJson.text(grantsFile(root))?.let(::JSONObject) ?: JSONObject()
        private fun grantKey(client: ComposioClient, slug: String, account: String) =
            ComposioKey.scope(client.grantScope() + ":" + slug + ":" + account)
        fun clearRemembered(context: Context) = synchronized(GRANT_LOCK) {
            SecureJson.write(grantsFile(context.noBackupFilesDir), "{}")
        }
    }
}
