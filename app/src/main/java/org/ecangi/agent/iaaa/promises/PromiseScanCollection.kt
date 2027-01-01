package org.ecangi.agent.iaaa.promises

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import org.ecangi.agent.iaaa.composio.GmailIntentLookup
import org.ecangi.agent.iaaa.composio.GmailReadSummary
import org.ecangi.agent.iaaa.spend.SpendMeter
import org.ecangi.agent.iaaa.screen.ScreenPolicy
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.time.Instant
import java.time.format.DateTimeParseException
import kotlin.coroutines.coroutineContext

/** Ordered fold of already authorized scan callbacks. No network, fallback, or publication decisions live here. */
internal object PromiseScanCollection {
    private const val UNSIGNED_BYTE_MASK = 0xff
    class Callbacks(
        val list: suspend (String) -> String,
        val nextPage: (suspend (String, String) -> String)?,
        val thread: suspend (String) -> String,
        val model: suspend (String) -> String,
        val checkAuthority: () -> Unit,
        val sweep: PromiseSweep = PromiseSweep()
    )

    suspend fun collect(
        callbacks: Callbacks, now: Long, cursors: PromiseScan.Cursors?, pinnedAccount: String?
    ): PromiseScan.Collection {
        val scan = Run(SealedMailbox(pinnedAccount), callbacks, now, cursors != null)
        val terms = callbacks.sweep.terms
        val sent = scan.page("in:sent$terms", cursors?.sent, cursors?.seenSent.orEmpty())
        val received = scan.page(
            "-in:sent -in:drafts -in:spam -in:trash$terms", cursors?.received, cursors?.seenReceived.orEmpty()
        )
        check(sent.rows != null || received.rows != null) { "GMAIL_NO_VERIFIED_LIST" }
        val listed = ListedMessages(sent.rows.orEmpty(), received.rows.orEmpty())
        for (threadId in listed.threadIds) scan.readThread(threadId, listed)
        return scan.finish(sent, received)
    }

    private class Run(
        private val mailbox: SealedMailbox, private val callbacks: Callbacks,
        private val now: Long, private val continuing: Boolean
    ) {
        private var partial = false
        private val records = mutableListOf<PromiseRecord>()
        private val reviewed = mutableSetOf<ReviewedPromiseSource>()

        private suspend fun active() {
            coroutineContext.ensureActive()
            if (ScreenPolicy.stopped.get()) throw CancellationException("STOPPED_BY_OWNER")
            callbacks.checkAuthority()
        }

        suspend fun page(query: String, start: String?, seen: Set<String>): PromiseMailboxPages.Result {
            if (continuing && start == null) return PromiseMailboxPages.Result(emptyMap(), false)
            val result = PromiseMailboxPages.read(callbacks.nextPage != null, ::active, start, seen) { cursor ->
                val raw = if (cursor == null) callbacks.list(query) else checkNotNull(callbacks.nextPage)(query, cursor)
                mailbox.data(raw, GmailReadSummary.SLUG)
            }
            if (result.partial) partial = true
            return result
        }

        suspend fun readThread(threadId: String, listed: ListedMessages) {
            active()
            val data = mailbox.data(callbacks.thread(threadId), GmailReadSummary.THREAD_SLUG)
            val projection = data?.let { projectThread(threadId, listed, it) }
            if (projection == null) {
                partial = true
                return
            }
            if (projection.partial) partial = true
            active()
            val ids = projection.messages.mapTo(hashSetOf()) { it.id }
            if (callbacks.sweep.known(threadId, ids)) return
            try {
                records += PromiseExtraction.extract(
                    threadId, projection.messages, now,
                    onReviewed = { sources, uncertain ->
                        if (uncertain) partial = true
                        sources.forEach { reviewed += ReviewedPromiseSource(threadId, it) }
                    }
                ) { input ->
                    active()
                    completeOnce(input, callbacks.model)
                }
                callbacks.sweep.seen(threadId, projection.messages)
            } catch (_: IllegalArgumentException) {
                // A completed extraction with invalid output never invalidates other verified threads.
                partial = true
            }
        }

        fun finish(sent: PromiseMailboxPages.Result, received: PromiseMailboxPages.Result): PromiseScan.Collection {
            val scope = mailbox.scope()
            val scoped = records.map { row ->
                checkNotNull(scope)
                row.copy(id = digest("$scope:${row.id}"), sourceAccount = scope)
            }
            return PromiseScan.Collection(scoped, partial, scope, reviewed,
                PromiseScan.Cursors(sent.nextCursor, received.nextCursor, sent.seen, received.seen))
        }
    }

    private class SealedMailbox(private var account: String?) {
        fun scope(): String? = account?.let(::scopeOf)

        fun data(raw: String, expectedSlug: String): JSONObject? {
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
            // The exact empty projection is recoverable only after authenticating the enclosing receipt.
            return receipt.optJSONObject("data")?.takeUnless {
                expectedSlug == GmailReadSummary.THREAD_SLUG &&
                    it.length() == 1 && it.opt("thread_data_unavailable") == true
            }
        }
    }

    private class ListedMessages(private val sent: Map<String, String>, private val received: Map<String, String>) {
        init {
            check(sent.keys.intersect(received.keys).isEmpty()) { "GMAIL_DIRECTION_AMBIGUOUS" }
        }
        val threadIds: List<String> get() = (sent.values + received.values).distinct()

        fun direction(id: String, threadId: String): PromiseKind? = when (threadId) {
            sent[id] -> PromiseKind.OWED_BY_OWNER
            received[id] -> PromiseKind.OWED_TO_OWNER
            else -> null
        }

        fun verifyMembership(threadId: String, ids: Set<String>) {
            check((sent.filterValues { it == threadId }.keys + received.filterValues { it == threadId }.keys)
                .all { it in ids }) { "GMAIL_THREAD_MISSING_MESSAGE" }
        }
    }

    private class Projection(val messages: List<PromiseExtraction.Message>, val partial: Boolean)

    private fun projectThread(threadId: String, listed: ListedMessages, data: JSONObject): Projection? {
        check(data.optString("thread_id") == threadId) { "GMAIL_THREAD_MISMATCH" }
        val omitted = data.optInt("omitted", -1)
        check(omitted >= 0) { "GMAIL_THREAD_INVALID" }
        val rows = data.optJSONArray("messages")
        return if (omitted > 0 || data.optBoolean("more") || rows == null) null else projectRows(threadId, listed, rows)
    }

    private fun projectRows(threadId: String, listed: ListedMessages, rows: JSONArray): Projection? {
        val ids = mutableSetOf<String>()
        val messages = mutableListOf<PromiseExtraction.Message>()
        var incomplete = false
        var partial = false
        for (index in 0 until rows.length()) {
            val row = rows.getJSONObject(index)
            val id = checkNotNull(GmailIntentLookup.id(row.opt("message_id"))) { "GMAIL_MESSAGE_ID_INVALID" }
            check(ids.add(id)) { "GMAIL_THREAD_DUPLICATE_MESSAGE" }
            val body = row.opt("untrusted_body") as? String
            val meta = row.optJSONObject("promise_identity")
            val kind = listed.direction(id, threadId)
            if (body == null || meta == null || incompleteBody(row)) {
                if (kind == null && verifiedAutomation(meta)) partial = true else incomplete = true
                continue
            }
            val projected = projectMessage(id, kind, row, meta, body)
            if (projected.partial) partial = true
            messages += projected.message
        }
        listed.verifyMembership(threadId, ids)
        return if (incomplete) null else Projection(messages, partial)
    }

    private fun incompleteBody(row: JSONObject): Boolean =
        row.optBoolean("body_unavailable") || row.optBoolean("body_truncated")

    // An already identified automated history row would be filtered from extraction even with a body.
    // Its absence still makes the scan partial, and no selected or unidentified row can take this path.
    private fun verifiedAutomation(meta: JSONObject?): Boolean {
        val author = meta?.takeIf { it.opt("automated") == true }?.optJSONObject("from") ?: return false
        return (author.opt("address") as? String)?.isNotBlank() == true &&
            (author.opt("name") as? String)?.isNotBlank() == true
    }

    private class ProjectedMessage(val message: PromiseExtraction.Message, val partial: Boolean)

    private fun projectMessage(
        id: String, kind: PromiseKind?, row: JSONObject, meta: JSONObject, body: String
    ): ProjectedMessage {
        val peer = meta.optJSONObject(if (kind == PromiseKind.OWED_BY_OWNER) "to" else "from")
        val address = peer?.optString("address").orEmpty()
        val name = peer?.optString("name").orEmpty()
        val attributed = address.isNotBlank() && name.isNotBlank()
        val automated = meta.optBoolean("automated")
        val eligible = kind != null && attributed && !meta.optBoolean("self_mail")
        return ProjectedMessage(PromiseExtraction.Message(
            id, kind ?: PromiseKind.OWED_TO_OWNER,
            name, address, body, automated = automated, eligible = eligible, sentAt = sourceTime(row)
        ), kind != null && !attributed && !automated)
    }

    private suspend fun completeOnce(input: String, model: suspend (String) -> String): String = try {
        model(input)
    } catch (e: CancellationException) {
        throw e
    } catch (e: PromiseScan.IncompleteRead) {
        throw e
    } catch (e: SpendMeter.BudgetReached) {
        throw e   // he is told that it waits for his budget
    } catch (_: Exception) {
        // A transport/provider failure with an unknown outcome is terminal.
        throw PromiseScan.ExtractionUnavailable()
    }

    /** What the rows of one linked account are saved under. */
    internal fun scopeOf(account: String): String = digest("gmail:$account")

    internal fun digest(value: String): String =
        MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it.toInt() and UNSIGNED_BYTE_MASK) }

    private fun sourceTime(row: JSONObject): Instant? {
        val value = row.opt("promise_message_time") as? String ?: return null
        return try { Instant.parse(value) } catch (_: DateTimeParseException) { null }
    }
}
