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
import org.ecangi.agent.iaaa.ask
import org.ecangi.agent.iaaa.composio.AccountRules
import org.ecangi.agent.iaaa.composio.AccountRulesText
import org.ecangi.agent.iaaa.composio.ComposioClient
import org.ecangi.agent.iaaa.composio.ComposioExecutionTool
import org.ecangi.agent.iaaa.composio.ComposioKey
import org.ecangi.agent.iaaa.composio.ComposioLinkState
import org.ecangi.agent.iaaa.composio.ComposioRun
import org.ecangi.agent.iaaa.composio.GmailTools
import org.ecangi.agent.iaaa.composio.PromiseGmailRun
import org.ecangi.agent.iaaa.composio.withDispatchFence
import org.ecangi.agent.iaaa.phone.PhoneIntents
import org.ecangi.agent.iaaa.screen.ScreenPolicy
import org.ecangi.agent.iaaa.spend.SpendMeter
import org.json.JSONArray
import org.json.JSONObject
import kotlin.coroutines.coroutineContext

internal object PromiseScan {
    class Mailbox(val present: () -> Boolean, val client: () -> ComposioClient)
    class Inputs(val mailbox: () -> Mailbox, val model: () -> LLMProvider, val sweep: PromiseSweep = PromiseSweep()) {
        companion object {
            fun forApp(context: Context, sweep: PromiseSweep = PromiseSweep()) = Inputs(
                { ComposioKey(context).let { Mailbox(it::present, it::client) } },
                { ModelProviderFactory.create(context) }, sweep)
        }
    }

    class ScanResult(
        val added: Int, val partial: Boolean, val continuation: Continuation?, val sourceAccount: String?
    )
    class Cursors(
        val sent: String?,
        val received: String?,
        val seenSent: Set<String> = emptySet(),
        val seenReceived: Set<String> = emptySet()
    ) {
        fun hasMore() = sent != null || received != null
    }

    // Raw provider account and opaque cursors remain in memory for this screen only.
    class Continuation(
        val key: Mailbox,
        val client: ComposioClient,
        val account: String,
        val pages: Cursors
    )
    data class Collection(
        val records: List<PromiseRecord>,
        val partial: Boolean,
        val sourceAccount: String?,
        val reviewed: Set<ReviewedPromiseSource> = emptySet(),
        val cursors: Cursors? = null
    )

    class NotConnected : IllegalStateException("GMAIL_NOT_CONNECTED")
    class Unavailable : CancellationException("GMAIL_MODULE_UNAVAILABLE")
    internal class IncompleteRead : IllegalArgumentException("GMAIL_DATA_INCOMPLETE")
    internal class ExtractionUnavailable : IllegalStateException("PROMISE_MODEL_UNAVAILABLE")

    suspend fun run(
        context: Context, approvals: SessionToolApproval, lease: PromisePublication.Lease,
        continuation: Continuation? = null,
        inputs: Inputs = Inputs.forApp(context)
    ): ScanResult = withContext(Dispatchers.IO) {
        val scanContext = coroutineContext
        fun authorized() {
            scanContext.ensureActive()
            if (ScreenPolicy.stopped.get()) throw CancellationException("STOPPED_BY_OWNER")
            if (!lease.active()) throw Unavailable()
        }
        authorized()
        val key = continuation?.key ?: inputs.mailbox()
        if (!key.present()) throw NotConnected()
        val pinnedClient = runInterruptible { key.client() }
        val scan = PromiseGmailRun(::authorized)
        if (continuation != null) {
            check(continuation.client === pinnedClient) { "GMAIL_KEY_CHANGED" }
            scan.bind(continuation.account)
        } else inputs.sweep.account?.let(scan::bind)
        requireConnection(pinnedClient, scan)
        val gmail = GmailTools(ComposioExecutionTool(
            clientSource = {
                authorized()
                key.client().also { check(it === pinnedClient) { "GMAIL_KEY_CHANGED" } }
            },
            root = context.noBackupFilesDir,
            previewLanguage = { org.ecangi.agent.cleanv2.AppLanguage.current(context) },
            spend = SpendMeter.Store(context),
            stopped = { !lease.active() }
        ))
        val provider = extractionProvider(inputs.model())
        val scanned = withContext(PhoneIntents.Owner("Scan Gmail for commitments") +
            ComposioRun(approvals) + PromiseMailRead + scan) {
            collect({ query -> gmail.promisePage(query, PromiseMailboxPages.PAGE_SIZE, null) },
                { thread -> gmail.thread.execute(JSONObject().put("thread_id", thread)) },
                { prompt ->
                    val input = JSONArray().put(JSONObject().put("role", "user").put("content", prompt))
                    val turn = provider.ask(input)
                    if (turn.toolCalls.isNotEmpty() || turn.finishReason == "length") {
                        throw IncompleteRead()
                    }
                    turn.content ?: throw IncompleteRead()
                }, System.currentTimeMillis(), CollectionAccess(
                    checkAuthority = ::authorized,
                    nextPage = { query, cursor -> gmail.promisePage(query, PromiseMailboxPages.PAGE_SIZE, cursor) },
                    cursors = continuation?.pages, pinnedAccount = continuation?.account ?: inputs.sweep.account,
                    sweep = inputs.sweep
                ))
        }
        ensureActive()
        authorized()
        val persistable = scanned.records.filter(PromiseStore::isPersistable)
        ensureActive()
        authorized()
        val dropped = (scanned.records - persistable.toSet()).mapTo(hashSetOf()) {
            ReviewedPromiseSource(it.sourceThreadId, it.sourceMessageId)
        }
        val store = PromiseStore(context.filesDir, otherRoutes(scan))
        val added = store.mergeScan(persistable, scanned.sourceAccount, scanned.reviewed - dropped, lease) {
            scanContext.ensureActive()
        }
        val pages = scanned.cursors?.takeIf(Cursors::hasMore)
        val next = pages?.let { Continuation(key, pinnedClient, checkNotNull(scan.account), it) }
        ScanResult(added, scanned.partial || dropped.isNotEmpty(), next, scanned.sourceAccount)
    }

    /** The same Gmail can be linked through Composio and directly; its rows keep the scope that saved them first. */
    private fun otherRoutes(scan: PromiseGmailRun): Set<String> = scan.account?.let { account ->
        AccountRulesText.otherRoute(AccountRules.all(), account, "gmail").keys.map(PromiseScanCollection::scopeOf)
    }.orEmpty().toSet()

    private suspend fun requireConnection(client: ComposioClient, scan: PromiseGmailRun) {
        val toolkit = runInterruptible {
            client.withDispatchFence(scan.requireActive) {
                client.toolkits("gmail").singleOrNull { it.slug == "gmail" }
            }
        }
        coroutineContext.ensureActive()
        scan.requireActive()
        if (toolkit?.connectionStatus in ComposioLinkState.LINKABLE + "pending" || toolkit?.enabled == false) {
            throw NotConnected()
        }
        check(toolkit?.connected == true) { "GMAIL_CONNECTION_UNVERIFIED" }
    }

    // Gmail tool data stays on the approved primary route, never the cross-provider fallback.
    internal fun extractionProvider(configured: LLMProvider): LLMProvider =
        if (configured is GeminiFallbackProvider) configured.primary else configured

    class CollectionAccess(
        val checkAuthority: () -> Unit = {},
        val nextPage: (suspend (String, String) -> String)? = null,
        val cursors: Cursors? = null,
        val pinnedAccount: String? = null,
        val sweep: PromiseSweep = PromiseSweep()
    )

    internal suspend fun collect(
        list: suspend (String) -> String,
        thread: suspend (String) -> String,
        model: suspend (String) -> String,
        now: Long,
        access: CollectionAccess = CollectionAccess()
    ): Collection = PromiseScanCollection.collect(
        PromiseScanCollection.Callbacks(list, access.nextPage, thread, model, access.checkAuthority, access.sweep),
        now, access.cursors, access.pinnedAccount
    )
}
