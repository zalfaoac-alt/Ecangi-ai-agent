package org.ecangi.agent.iaaa.composio
import android.content.Context
import java.io.File
import java.util.Locale
import java.util.UUID
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.runInterruptible
import org.ecangi.agent.cleanv2.SessionToolApproval
import org.ecangi.agent.iaaa.NativeTool
import org.ecangi.agent.iaaa.ToolDefinition
import org.ecangi.agent.iaaa.actions.ActionTrail
import org.ecangi.agent.iaaa.deepmemory.SecureJson
import org.ecangi.agent.iaaa.mcp.EffectProof
import org.ecangi.agent.iaaa.phone.PhoneIntents
import org.ecangi.agent.iaaa.screen.ScreenPolicy
import org.ecangi.agent.iaaa.selfcheck.SelfCheckBoundary
import org.ecangi.agent.iaaa.spend.SpendMeter
import org.ecangi.agent.iaaa.spend.SpendText
import org.json.JSONObject
internal class ComposioExecutionTool(
    private val clientSource: () -> ComposioClient, private val root: File,
    private val previewLanguage: () -> String = { Locale.getDefault().language },
    private val spend: org.ecangi.agent.iaaa.spend.SpendMeter.Store? = null,
    private val stopped: () -> Boolean = ScreenPolicy.stopped::get,
    private val attachmentFiles: GmailAttachmentFiles? = null
) : NativeTool {
    constructor(keys: ComposioKey, context: Context) : this(keys::client, context.noBackupFilesDir,
        { org.ecangi.agent.cleanv2.AppLanguage.current(context) }, SpendMeter.Store(context),
        attachmentFiles = GmailAttachmentFiles.forApp(context))
    private fun auditBlocked(review: ComposioClient.Reviewed, sole: String?, slug: String): Boolean =
        notReadOnlyGmail(review) || sole == null || slug !in setOf(GmailReadSummary.SLUG, GmailReadSummary.MESSAGE_SLUG)
    private fun notReadOnlyGmail(review: ComposioClient.Reviewed): Boolean = review.toolkit != "gmail" ||
        review.tier != ComposioGate.Tier.READ_ONLY || review.showsChargeWarning
    override val definition = ToolDefinition(NAME, "Run an external app tool for the present owner. " +
        "Use the discovered tool slug and exact arguments. Eagle handles account choice, charges and approval. " +
                "Report what the result says and never repeat a call whose outcome is unknown. Delete mail only when he himself asks: " +
                "first show him the messages and their number, prefer Trash, and say when it cannot be undone.",
        JSONObject("""{"type":"object","properties":{"tool_slug":{"type":"string"},"arguments":{"type":"object"}},"required":["tool_slug","arguments"],"additionalProperties":false}"""))
    override suspend fun execute(arguments: JSONObject): String {
        val ctx = coroutineContext
        val turn = ctx[ComposioRun] ?: return refused("PERMISSION_DENIED")
        val promise = ctx[PromiseGmailRun]
        promise?.requireActive?.invoke()
        val auditSession = ctx[SelfCheckBoundary.Key]
        val radarRead = ctx[org.ecangi.agent.iaaa.radar.RadarGmailReadScope]
        val readFence: (() -> Unit)? = if (promise == null && radarRead == null) null else ({
            ctx.ensureActive()
            promise?.requireActive?.invoke()
            if (stopped() || radarRead?.active() == false) throw CancellationException("Read scope stopped")
        })
        val paid = auditSession?.let { it.paid ?: return refused(SelfCheckBoundary.BLOCKED) }
        val approval = turn.authorization as? SessionToolApproval ?: return refused("PERMISSION_DENIED")
        if (ctx[PhoneIntents.UnattendedKey] != null || ctx[PhoneIntents.Owner]?.text.isNullOrBlank() ||
            stopped() || turn.unresolved) return refused("PERMISSION_DENIED")
        val slug = (arguments.opt("tool_slug") as? String)?.takeIf(ComposioClient::id)
            ?: return refused("INVALID_ARGUMENT")
        ComposioOffers.replacement(slug)?.let { current ->
            return JSONObject(refused("DEPRECATED_TOOL")).put("replacement", current)
                .put("instruction", "Rediscover the current tool and its input schema; no action was sent.").toString()
        }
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
        val phase = ComposioDispatchProof()
        var app: String? = null
        var audit: File? = null
        var entry: JSONObject? = null
        return try {
            val client = runInterruptible(Dispatchers.IO) { clientSource() }
            val review = stoppableExchange {
                client.withDispatchFence(readFence) {
                    client.review(slug, allowSessionChanges = auditSession == null)
                }
            }
            if (radarRead != null && !radarRead.permits(review)) return refused("RADAR_READ_ONLY_REQUIRED")
            app = review.toolkit
            phase.reviewed(review)
            val unboundCursor = args.has("page_token") && promise?.account == null
            if (promise != null && (!promise.isReadAllowed(review) || unboundCursor))
                return refused("GMAIL_SCAN_READ_NOT_ALLOWED")
            if (review.tier == ComposioGate.Tier.MONEY && org.ecangi.agent.iaaa.mcp.McpFinancial.privateInput(args))
                return refused("PRIVATE_INPUT_BLOCKED") // his card and account numbers never leave the phone
            val strict = ComposioGate.asksEachTime(review.tier) // Gmail writes are forced STRICT by catalog review.
            if (attaching && (review.toolkit != "gmail" || !strict)) return refused("ATTACHMENT_REVIEW_UNSAFE")
            if (source != null) {
                if (!review.attachmentFields.containsAll(setOf("attachment", "thread_id", "recipient_email",
                    "message_body")))
                    return refused("ATTACHMENT_SCHEMA_UNAVAILABLE")
                snapshot = runInterruptible(Dispatchers.IO) { checkNotNull(attachmentFiles).snapshot(source) }
            }
            val accounts = review.accounts.map { it.id }
            val pinned = promise?.account ?: radarRead?.boundAccount()
            if (pinned != null && (pinned !in accounts || AccountRules.needsApproval(pinned)))
                return refused(if (promise != null) "GMAIL_ACCOUNT_CHANGED" else "RADAR_ACCOUNT_CHANGED")
            val sole = accounts.singleOrNull()
            if (auditSession != null && auditBlocked(review, sole, slug)) return refused(SelfCheckBoundary.BLOCKED)
            val trustKey = sole?.let { grantKey(client, review, it) }
            val remembered = promise == null && !strict && trustKey != null && runInterruptible(Dispatchers.IO) {
                synchronized(GRANT_LOCK) { grants(root).opt(trustKey) == true }
            }
            val mayRemember = radarRead == null && promise == null && review.tier.canRemember
            val singleAccountNeedsNoPicker = sole != null && !turn.carriesFound(args, ctx[PhoneIntents.Owner]) &&
                (ComposioGate.readsFreely(review) || remembered || promise != null || radarRead != null) &&
                !AccountRules.needsApproval(sole)
            val selected = if (pinned != null || singleAccountNeedsNoPicker) null
            else approval.confirmConnector(
                review.toolkit, ComposioApprovalPreview.text(review, args, previewLanguage()) +
                (snapshot?.let { "\n\n" + it.words(direct = review.session == DirectGmail.SESSION) } ?: "") +
                (if (download?.operation == GmailAttachmentRequest.SAVE)
                    "\n\n" + org.ecangi.agent.cleanv2.tr("يُحفظ ملفاً جديداً في التنزيلات، ولا يحل محل ملف عندك.") else "") +
                (if (strict) GmailDuplicateGuard.warning(duplicateKey, System.currentTimeMillis(),
                    previewLanguage() == "ar") else ""),
                review.accounts.map { it.id to it.label }, strict, mayRemember)
                ?: return refused("DENIED_OR_TIMED_OUT")
            val account = ComposioGate.chooseAccount(accounts, pinned ?: selected?.account)
                ?: return refused("ACCOUNT_REQUIRED")
            ctx[ActionTrail]?.used(review.accounts.first { it.id == account }.label)
            if (radarRead?.bind(account, client.grantScope()) == false) return refused("RADAR_ACCOUNT_CHANGED")
            val response = stoppableExchange {
                // Recheck the catalog, live owner key, chosen account and session after any wait for consent.
                if (clientSource() !== client) return@stoppableExchange refused("REVIEW_CHANGED")
                if (selected != null || radarRead != null) {
                    val current = client.withDispatchFence(readFence) { client.review(slug) }
                    if (current != review) return@stoppableExchange refused("REVIEW_CHANGED")
                }
                promise?.bind(account)
                ctx.ensureActive()
                // Budget for Composio reached, or none set: a tool that may charge is not sent (free reads still run).
                if (review.showsChargeWarning &&
                    spend?.status(org.ecangi.agent.iaaa.spend.SpendMeter.COMPOSIO)?.closed == true)
                    return@stoppableExchange SpendText.refusal("Composio")
                if (stopped() || radarRead?.active() == false || !turn.reserve(slug, args))
                    return@stoppableExchange refused("STOPPED_OR_REPEAT")
                if (auditSession == null) {
                    audit = File(root, "composio-action-log/" + UUID.randomUUID() + ".json")
                    entry = JSONObject().put("when_utc", java.time.Instant.now().toString()).put("ordered_by", "owner")
                        .put("app", review.toolkit).put("slug", slug).put("account", account)
                        .put("arguments_sha256", ComposioKey.scope(argsText)).put("result", "OUTCOME_UNKNOWN")
                    snapshot?.let { entry?.put("attachment_sha256", it.sha256) }
                    SecureJson.write(checkNotNull(audit), checkNotNull(entry).toString())
                }
                ctx.ensureActive()
                if (stopped() || radarRead?.active() == false) return@stoppableExchange refused("STOPPED")
                val active = {
                    ctx.ensureActive()
                    AccountRules.recheck(account, approved = selected != null)
                    if (stopped() || clientSource() !== client) throw CancellationException("Scope stopped or changed")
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
                        phase.staging()
                        put("attachment", client.stageReplyFile(checkNotNull(snapshot), review))
                        active()
                        if (client.recheck(review) != review) attachmentFail("ATTACHMENT_REVIEW_CHANGED")
                    }
                    else -> zoned(slug, JSONObject(argsText))
                }
                if (part != null || snapshot != null) active() else AccountRules.recheck(account, selected != null)
                val permit = paid?.beforeDispatch(SpendMeter.COMPOSIO)
                var measured: Long? = null
                val result = if (part?.inline != null) null else try {
                    phase.sending()
                    if (strict) GmailDuplicateGuard.record(duplicateKey, System.currentTimeMillis())
                    client.withDispatchFence(readFence) {
                        client.execute(review.copy(silent = selected == null), account, actualArgs,
                            allowSessionChanges = auditSession == null, mayRetry = {
                                ctx.ensureActive().also { AccountRules.recheck(account, selected != null) }
                                promise == null && !stopped() && radarRead?.active() != false && clientSource() === client
                            })
                    }.also { measured = chargeMicros(it.charge) }
                } catch (e: ComposioFailure) {
                    measured = chargeMicros(e.charge)
                    throw e
                } finally {
                    if (permit != null) paid.afterDispatch(permit, measured)
                }
                result?.charge?.let { c -> spend?.record(SpendMeter.COMPOSIO, java.time.Instant.now(), chargeMicros(c)) }
                if (radarRead != null && result?.charge != null) turn.markUnresolved()
                val receipt = JSONObject().put("slug", slug).put("toolkit", review.toolkit)
                    .put("success", true).put("result_type", result?.resultType ?: "completed").put("instant_charge",
                        result?.charge)
                    .put("read_only",
                        download?.operation == GmailAttachmentRequest.READ || review.tier == ComposioGate.Tier.READ_ONLY)
                if (part != null) {
                    active()
                    if (downloaded == null) downloaded = client.downloadAttachment(result?.data, part, review)
                    receipt.put("attachment_operation", download?.operation)
                        .put("attachment_source", if (part.inline != null) "inline_message" else "provider_attachment")
                } else if (snapshot != null) receipt.put("attachment_uploaded", true)
                else result?.data?.let {
                    val data = (if (review.toolkit == "gmail")
                        GmailReadSummary.compact(slug, it,
                            promise != null) else null) ?: it
                    if (promise != null) receipt.put("promise_account", account)
                    val limit = if (data === it) 6_000 else 18_000
                    if (data.toString().length <= limit) receipt.put("data", data)
                    else receipt.put("data_omitted", true)
                }
                if (auditSession == null) SecureJson.write(checkNotNull(audit), checkNotNull(entry).put("result",
                    if (part != null) "ATTACHMENT_FETCHED_LOCAL_PENDING" else result?.resultType ?: "OUTCOME_UNKNOWN")
                    .put("instant_charge", result?.charge).toString())
                if (selected?.remember == true && mayRemember && result?.charge == null)
                    runCatching { synchronized(GRANT_LOCK) {
                        SecureJson.write(grantsFile(root), grants(root).put(grantKey(client, review, account),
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
            SpendText.refusal("Composio")
        } catch (e: GmailAttachmentFailure) {
            if (audit != null) runInterruptible(Dispatchers.IO) { runCatching {
                SecureJson.write(checkNotNull(audit), checkNotNull(entry).put("result", e.code).toString())
            } }
            JSONObject(refused(e.code)).put("slug", slug).put("toolkit", app).put("result_type", "failed").toString()
        } catch (e: ComposioFailure) {
            val status = phase.status(e)
            if (status == "OUTCOME_UNKNOWN" || (phase.sent && e.charge != null)) turn.markUnresolved()
            if (phase.sent) e.charge?.let { c ->
                spend?.record(SpendMeter.COMPOSIO, java.time.Instant.now(), chargeMicros(c))
            }
            if (audit != null) runInterruptible(Dispatchers.IO) { runCatching {
                SecureJson.write(checkNotNull(audit), checkNotNull(entry).put("result", status)
                    .put("instant_charge", e.charge).toString())
            } }
            val known = if (!phase.sent && e.code == ComposioError.NOT_FOUND) turn.discovered() else emptyList()
            SignInEnded.guide(JSONObject(refused(e.code.name)).put("slug", slug).put("toolkit", app)
                .put("result_type", status).put("instant_charge", e.charge)
                .put("retry_after_seconds", e.retryAfterSeconds).put("provider_status", e.outcome)
                .put(EffectProof.FIELD, phase.proof(e.charge != null, turn.unresolved)), e, phase.sent, known).toString()
        } catch (_: Exception) {
            if (phase.sent) turn.markUnresolved()
            JSONObject(refused("PROVIDER")).put("result_type", if (phase.sent) "OUTCOME_UNKNOWN" else "blocked")
                .put(EffectProof.FIELD, phase.proof(charged = false, turn.unresolved)).toString()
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
    companion object {
        const val NAME = "composio_execute"
        private val GRANT_LOCK = Any()
        private fun refused(reason: String) = JSONObject().put("success", false)
            .put("error", JSONObject().put("code", reason)).toString()
        private fun grantsFile(root: File) = File(root, "composio-allow-always.json")
        private fun grants(root: File) = SecureJson.text(grantsFile(root))?.let(::JSONObject) ?: JSONObject()
        private fun grantKey(client: ComposioClient, review: ComposioClient.Reviewed, account: String) =
            ComposioKey.scope(client.grantScope() + ":" + ComposioGate.grantSlug(review) + ":" + account)
        fun clearRemembered(context: Context) = synchronized(GRANT_LOCK) {
            SecureJson.write(grantsFile(context.noBackupFilesDir), "{}")
        }
    }
}
