package org.ecangi.agent.iaaa.promises

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.ecangi.agent.cleanv2.SessionToolApproval
import org.ecangi.agent.iaaa.ModelProviderFactory
import org.ecangi.agent.iaaa.composio.ComposioExecutionTool
import org.ecangi.agent.iaaa.composio.ComposioKey
import org.ecangi.agent.iaaa.composio.ComposioRun
import org.ecangi.agent.iaaa.composio.GmailIntentLookup
import org.ecangi.agent.iaaa.composio.GmailTools
import org.ecangi.agent.iaaa.phone.PhoneIntents
import org.ecangi.agent.iaaa.screen.ScreenPolicy
import org.json.JSONArray
import org.json.JSONObject
import kotlin.coroutines.coroutineContext

internal object PromiseScan {
    data class ScanResult(val added: Int, val partial: Boolean)
    data class Collection(val records: List<PromiseRecord>, val partial: Boolean)

    class NotConnected : IllegalStateException("GMAIL_NOT_CONNECTED")
    private const val LIMIT = 20
    private const val SENT = "in:sent"
    private const val RECEIVED = "-in:sent -in:drafts -in:spam -in:trash"

    suspend fun run(context: Context, approvals: SessionToolApproval): ScanResult = withContext(Dispatchers.IO) {
        check(!ScreenPolicy.stopped.get()) { "STOPPED_BY_OWNER" }
        val key = ComposioKey(context)
        if (!key.present()) throw NotConnected()
        val toolkit = key.client().toolkits("gmail").singleOrNull { it.slug == "gmail" }
        if (toolkit?.connectionStatus in setOf("not_connected", "pending") || toolkit?.enabled == false) {
            throw NotConnected()
        }
        check(toolkit?.connected == true) { "GMAIL_CONNECTION_UNVERIFIED" }
        val gmail = GmailTools(ComposioExecutionTool(key, context))
        val provider = ModelProviderFactory.create(context)
        val store = PromiseStore(context.filesDir)
        val scanned = withContext(PhoneIntents.Owner("Scan Gmail for commitments") +
            ComposioRun(approvals) + PromiseMailRead) {
            collect({ query -> gmail.list.execute(JSONObject().put("query", query).put("max_results", LIMIT)) },
                { thread -> gmail.thread.execute(JSONObject().put("thread_id", thread)) },
                { prompt ->
                    val input = JSONArray().put(JSONObject().put("role", "user").put("content", prompt))
                    val turn = provider.complete(input, JSONArray(), "none")
                    check(turn.toolCalls.isEmpty() && turn.finishReason != "length") { "INVALID_EXTRACTION" }
                    checkNotNull(turn.content) { "EMPTY_EXTRACTION" }
                }, System.currentTimeMillis())
        }
        ensureActive()
        check(!ScreenPolicy.stopped.get()) { "STOPPED_BY_OWNER" }
        val persistable = scanned.records.filter(PromiseStore::isPersistable)
        ScanResult(store.merge(persistable), scanned.partial || persistable.size != scanned.records.size)
    }

    internal suspend fun collect(
        list: suspend (String) -> String,
        thread: suspend (String) -> String,
        model: suspend (String) -> String,
        now: Long
    ): Collection {
        var account: String? = null
        fun data(raw: String): JSONObject {
            val receipt = JSONObject(raw)
            check(receipt.opt("success") == true && receipt.opt("read_only") == true) { "GMAIL_READ_FAILED" }
            val current = receipt.optString("promise_account")
            check(current.isNotBlank() && (account == null || account == current)) { "GMAIL_ACCOUNT_CHANGED" }
            account = current
            return checkNotNull(receipt.optJSONObject("data")) { "GMAIL_DATA_UNAVAILABLE" }
        }
        val sentPage = data(list(SENT))
        val receivedPage = data(list(RECEIVED))
        var partial = sentPage.optBoolean("more") || receivedPage.optBoolean("more")
        val sent = observations(sentPage)
        val received = observations(receivedPage)
        check(sent.keys.intersect(received.keys).isEmpty()) { "GMAIL_DIRECTION_AMBIGUOUS" }
        val records = mutableListOf<PromiseRecord>()
        for (threadId in (sent.values + received.values).distinct()) {
            coroutineContext.ensureActive()
            check(!ScreenPolicy.stopped.get()) { "STOPPED_BY_OWNER" }
            val mail = data(thread(threadId))
            check(mail.optString("thread_id") == threadId) { "GMAIL_THREAD_MISMATCH" }
            val omitted = mail.optInt("omitted", -1)
            check(omitted >= 0) { "GMAIL_THREAD_INVALID" }
            if (omitted > 0 || mail.optBoolean("more")) {
                partial = true
                continue
            }
            val rows = mail.getJSONArray("messages")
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
                    name, address, body, automated = automated, eligible = eligible
                )
            }
            check((sent.filterValues { it == threadId }.keys + received.filterValues { it == threadId }.keys)
                .all { it in ids }) { "GMAIL_THREAD_MISSING_MESSAGE" }
            if (bodyIncomplete) {
                partial = true
                continue
            }
            records += PromiseExtraction.extract(threadId, messages, now, model)
        }
        return Collection(records, partial)
    }

    private fun observations(data: JSONObject): Map<String, String> {
        val rows = data.getJSONArray("messages")
        check(data.optInt("omitted", -1) == 0) { "GMAIL_LIST_INCOMPLETE" }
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
