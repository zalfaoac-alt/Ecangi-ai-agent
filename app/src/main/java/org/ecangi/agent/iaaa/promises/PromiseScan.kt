package org.ecangi.agent.iaaa.promises

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import org.ecangi.agent.cleanv2.SessionToolApproval
import org.ecangi.agent.iaaa.GeminiFallbackProvider
import org.ecangi.agent.iaaa.LLMProvider
import org.ecangi.agent.iaaa.ModelProviderFactory
import org.ecangi.agent.iaaa.composio.ComposioExecutionTool
import org.ecangi.agent.iaaa.composio.ComposioKey
import org.ecangi.agent.iaaa.composio.ComposioRun
import org.ecangi.agent.iaaa.composio.GmailIntentLookup
import org.ecangi.agent.iaaa.composio.GmailReadSummary
import org.ecangi.agent.iaaa.composio.GmailTools
import org.ecangi.agent.iaaa.phone.PhoneIntents
import org.ecangi.agent.iaaa.screen.ScreenPolicy
import org.ecangi.agent.iaaa.spend.SpendMeter
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.time.Instant
import java.time.format.DateTimeParseException
import kotlin.coroutines.coroutineContext

internal object PromiseScan {
    data class ScanResult(val added: Int, val partial: Boolean)
    data class Collection(
        val records: List<PromiseRecord>,
        val partial: Boolean,
        val sourceAccount: String?,
        val reviewed: Set<ReviewedPromiseSource> = emptySet()
    )

    class NotConnected : IllegalStateException("GMAIL_NOT_CONNECTED")
    class Unavailable : IllegalStateException("GMAIL_MODULE_UNAVAILABLE")
    private class IncompleteRead : IllegalArgumentException("GMAIL_DATA_INCOMPLETE")
    private class ExtractionUnavailable : IllegalStateException("PROMISE_MODEL_UNAVAILABLE")
    private const val LIMIT = 20
    private const val SENT = "in:sent"
    private const val RECEIVED = "-in:sent -in:drafts -in:spam -in:trash"

    suspend fun run(
        context: Context, approvals: SessionToolApproval, canReadGmail: () -> Boolean
    ): ScanResult = withContext(Dispatchers.IO) {
        fun authorized() {
            check(!ScreenPolicy.stopped.get()) { "STOPPED_BY_OWNER" }
            if (!canReadGmail()) throw Unavailable()
        }
        authorized()
        val key = ComposioKey(context)
        if (!key.present()) throw NotConnected()
        val pinnedClient = runInterruptible { key.client() }
        val toolkit = runInterruptible {
            authorized()
            pinnedClient.toolkits("gmail").singleOrNull { it.slug == "gmail" }
        }
        ensureActive()
        authorized()
        if (toolkit?.connectionStatus in setOf("not_connected", "pending") || toolkit?.enabled == false) {
            throw NotConnected()
        }
        check(toolkit?.connected == true) { "GMAIL_CONNECTION_UNVERIFIED" }
        val gmail = GmailTools(ComposioExecutionTool(
            clientSource = {
                authorized()
                key.client().also { check(it === pinnedClient) { "GMAIL_KEY_CHANGED" } }
            },
            root = context.noBackupFilesDir,
            previewLanguage = { context.resources.configuration.locales[0].language },
            spend = SpendMeter.Store(context),
            stopped = { ScreenPolicy.stopped.get() || !canReadGmail() }
        ))
        val provider = extractionProvider(ModelProviderFactory.create(context))
        val store = PromiseStore(context.filesDir)
        val scanned = withContext(PhoneIntents.Owner("Scan Gmail for commitments") +
            ComposioRun(approvals) + PromiseMailRead) {
            collect({ query -> gmail.list.execute(JSONObject().put("query", query).put("max_results", LIMIT)) },
                { thread -> gmail.thread.execute(JSONObject().put("thread_id", thread)) },
                { prompt ->
                    val input = JSONArray().put(JSONObject().put("role", "user").put("content", prompt))
                    val turn = provider.complete(input, JSONArray(), "none")
                    if (turn.toolCalls.isNotEmpty() || turn.finishReason == "length") throw IncompleteRead()
                    turn.content ?: throw IncompleteRead()
                }, System.currentTimeMillis(), ::authorized)
        }
        ensureActive()
        authorized()
        val persistable = scanned.records.filter(PromiseStore::isPersistable)
        ensureActive()
        authorized()
        val dropped = (scanned.records - persistable.toSet()).mapTo(hashSetOf()) {
            ReviewedPromiseSource(it.sourceThreadId, it.sourceMessageId)
        }
        val scanContext = coroutineContext
        val added = store.mergeScan(persistable, scanned.sourceAccount, scanned.reviewed - dropped) {
            scanContext.ensureActive()
            authorized()
        }
        ScanResult(added, scanned.partial || dropped.isNotEmpty())
    }

    // Gmail tool data stays on the approved primary route, never the cross-provider fallback.
    internal fun extractionProvider(configured: LLMProvider): LLMProvider =
        if (configured is GeminiFallbackProvider) configured.primary else configured

    internal suspend fun collect(
        list: suspend (String) -> String,
        thread: suspend (String) -> String,
        model: suspend (String) -> String,
        now: Long,
        checkAuthority: () -> Unit = {}
    ): Collection {
        var account: String? = null
        var partial = false
        fun data(raw: String, expectedSlug: String): JSONObject {
            val receipt = JSONObject(raw)
            check(receipt.opt("toolkit") == "gmail" && receipt.opt("slug") == expectedSlug) {
                "GMAIL_RECEIPT_MISMATCH"
            }
            check(receipt.isNull("instant_charge")) { "GMAIL_CHARGE_REPORTED" }
            check(receipt.opt("success") == true && receipt.opt("read_only") == true &&
                receipt.opt("result_type") == "completed") { "GMAIL_READ_UNCONFIRMED" }
            val current = receipt.opt("promise_account") as? String
            check(!current.isNullOrBlank() && (account == null || account == current)) { "GMAIL_ACCOUNT_CHANGED" }
            account = current
            return receipt.optJSONObject("data") ?: throw IncompleteRead()
        }
        suspend fun active() {
            coroutineContext.ensureActive()
            check(!ScreenPolicy.stopped.get()) { "STOPPED_BY_OWNER" }
            checkAuthority()
        }
        suspend fun page(query: String): Map<String, String>? {
            active()
            val raw = list(query)
            try {
                val page = data(raw, GmailReadSummary.SLUG)
                val omitted = page.optInt("omitted", -1)
                val rows = page.optJSONArray("messages") ?: throw IncompleteRead()
                check(omitted >= 0) { "GMAIL_LIST_INVALID" }
                val more = page.opt("more")
                if (more != false || omitted > 0 || rows.length() >= LIMIT) partial = true
                return observations(rows)
            } catch (_: IncompleteRead) {
                partial = true
                return null
            }
        }
        val sentPage = page(SENT)
        val receivedPage = page(RECEIVED)
        check(sentPage != null || receivedPage != null) { "GMAIL_NO_VERIFIED_LIST" }
        val sent = sentPage.orEmpty()
        val received = receivedPage.orEmpty()
        check(sent.keys.intersect(received.keys).isEmpty()) { "GMAIL_DIRECTION_AMBIGUOUS" }
        val records = mutableListOf<PromiseRecord>()
        val reviewed = mutableSetOf<ReviewedPromiseSource>()
        for (threadId in (sent.values + received.values).distinct()) {
            active()
            val raw = thread(threadId)
            val mail = try {
                data(raw, GmailReadSummary.THREAD_SLUG)
            } catch (_: IncompleteRead) {
                partial = true
                continue
            }
            check(mail.optString("thread_id") == threadId) { "GMAIL_THREAD_MISMATCH" }
            val omitted = mail.optInt("omitted", -1)
            check(omitted >= 0) { "GMAIL_THREAD_INVALID" }
            if (omitted > 0 || mail.optBoolean("more")) {
                partial = true
                continue
            }
            val rows = mail.optJSONArray("messages")
            if (rows == null) {
                partial = true
                continue
            }
            val ids = mutableSetOf<String>()
            val messages = mutableListOf<PromiseExtraction.Message>()
            var bodyIncomplete = false
            for (index in 0 until rows.length()) {
                val row = rows.getJSONObject(index)
                val id = checkNotNull(GmailIntentLookup.id(row.opt("message_id"))) { "GMAIL_MESSAGE_ID_INVALID" }
                check(ids.add(id)) { "GMAIL_THREAD_DUPLICATE_MESSAGE" }
                val body = row.opt("untrusted_body") as? String
                if (body == null || row.optBoolean("body_unavailable") || row.optBoolean("body_truncated")) {
                    bodyIncomplete = true
                    continue
                }
                val meta = row.getJSONObject("promise_identity")
                val outgoing = sent[id] == threadId
                val incoming = received[id] == threadId
                val peer = meta.optJSONObject(if (outgoing) "to" else "from")
                val address = peer?.optString("address").orEmpty()
                val name = peer?.optString("name").orEmpty()
                val eligible = (outgoing || incoming) && address.isNotBlank() && name.isNotBlank()
                val automated = meta.optBoolean("automated")
                if ((outgoing || incoming) && !eligible && !automated) partial = true
                messages += PromiseExtraction.Message(
                    id, if (outgoing) PromiseKind.OWED_BY_OWNER else PromiseKind.OWED_TO_OWNER,
                    name, address, body, automated = automated, eligible = eligible, sentAt = sourceTime(row)
                )
            }
            check((sent.filterValues { it == threadId }.keys + received.filterValues { it == threadId }.keys)
                .all { it in ids }) { "GMAIL_THREAD_MISSING_MESSAGE" }
            if (bodyIncomplete) {
                partial = true
                continue
            }
            active()
            try {
                records += PromiseExtraction.extract(threadId, messages, now, onReviewed = { sources, uncertain ->
                    if (uncertain) partial = true
                    sources.forEach { reviewed += ReviewedPromiseSource(threadId, it) }
                }) { input ->
                    active()
                    try {
                        model(input)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: IncompleteRead) {
                        throw e
                    } catch (_: Exception) {
                        // No new attempt after a transport or provider failure with an unknown outcome.
                        throw ExtractionUnavailable()
                    }
                }
            } catch (_: IllegalArgumentException) {
                // A completed extraction with invalid output never invalidates other verified threads.
                partial = true
            }
        }
        val scope = account?.let { digest("gmail:$it") }
        return Collection(records.map { row ->
            checkNotNull(scope)
            row.copy(id = digest("$scope:${row.id}"), sourceAccount = scope)
        }, partial, scope, reviewed)
    }

    private fun digest(value: String): String =
        MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it.toInt() and 255) }

    private fun sourceTime(row: JSONObject): Instant? {
        val value = row.opt("promise_message_time") as? String ?: return null
        return try { Instant.parse(value) } catch (_: DateTimeParseException) { null }
    }

    private fun observations(rows: JSONArray): Map<String, String> {
        return buildMap {
            repeat(rows.length()) { index ->
                val row = rows.getJSONObject(index)
                val id = checkNotNull(GmailIntentLookup.id(row.opt("message_id"))) { "GMAIL_MESSAGE_ID_INVALID" }
                val thread = checkNotNull(GmailIntentLookup.id(row.opt("thread_id"))) { "GMAIL_THREAD_ID_INVALID" }
                check(put(id, thread) == null) { "GMAIL_LIST_DUPLICATE_MESSAGE" }
            }
        }
    }
}
