package org.ecangi.agent.iaaa.deepmemory

import android.content.Context
import org.ecangi.agent.cleanv2.components.ChatMessage
import org.ecangi.agent.iaaa.ActionPolicy
import org.ecangi.agent.iaaa.MemoryProvider
import org.ecangi.agent.iaaa.ModelProviderFactory
import org.ecangi.agent.iaaa.StructuredReplyScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.withContext
import kotlinx.coroutines.CancellationException
import org.ecangi.agent.iaaa.ask
import java.io.File

// DeepMemory's learning after an answer (split from DeepMemory.kt; same behaviour): the owner's own words, the
// optional model extraction (privacy-filtered) and the rolling summary.

/** The owner's own words, read by fixed rules on the phone: confirmed facts, slots corrected with history. */
fun DeepMemory.learnLocally(context: Context, question: String): Int {
    val permit = MemorySwitch.permit(context)
    return MemoryBackup.stableLocalMemory(context, 0) {
        if (permit.holds()) learnWords(facts(context), question) else 0
    }
}

/**
 * The same after an answer, in its turn among other changes and after a running restore, never skipped because
 * something else was reading. What could not be saved is reported; his words stay in the conversation itself.
 */
internal suspend fun DeepMemory.rememberWords(context: Context, question: String) {
    val project = currentCoroutineContext()[ChatProject]?.name
    val permit = currentCoroutineContext()[MemorySwitch.Permit] ?: MemorySwitch.permit(context)
    if (!permit.holds()) return
    try {
        val entered = MemoryBackup.changeMemory(context, null) {
            // A queued writer must check again once the restore/write gate has actually admitted it.
            if (permit.holds()) MemoryWriteHealth.track(MemoryWriteHealth.Kind.FACTS) {
                val store = facts(context)
                learnWords(store, question, project).also { check(store.healthy() && !store.refused) {
                    "facts not saved" } }
            }
            Unit
        }
        if (entered == null && permit.holds()) MemoryWriteHealth.failed(MemoryWriteHealth.Kind.FACTS)
    } catch (e: CancellationException) { throw e }
    catch (_: Exception) { if (permit.holds()) MemoryWriteHealth.failed(MemoryWriteHealth.Kind.FACTS) }
}

internal fun learnWords(store: FactStore, question: String, project: String? = null): Int {
    // C4-AUD-04: only his own words become confirmed facts; quoted text (a forwarded message) is someone else's.
    // C4-AUD-07: an order to remember is saved (or refused) by the memory tool, never learned here as well.
    return LocalExtractor.extract(ActionPolicy.unquoted(question), rememberOrders = false).count { item ->
        (if (item.slot != null) store.upsertSlot(item.slot, item.text, item.kind) else
            store.add(item.text, item.kind, source = "owner",
            status = FactStore.Status.CONFIRMED, project = ChatProject.ofFact(item.kind, item.slot, project))) != null
    }
}

internal suspend fun DeepMemory.extract(context: Context, question: String, reply: String,
    previous: List<ChatMessage> = emptyList()) {
    val permit = currentCoroutineContext()[MemorySwitch.Permit] ?: MemorySwitch.permit(context)
    if (!permit.holds()) return
    // C4-AUD-07: words he quoted are someone else's. A question can also state something; what it asks is never kept.
    val asked = ActionPolicy.unquoted(question).trim()
    val chat = currentCoroutineContext()[ChatProject]
    val project = chat?.name
    val store = facts(context)
    // C4-AUD-08: the provider receives only what this question may disclose, after the secrets are removed; if the
    // notes cannot be read, the deleted-knowledge check cannot run, so nothing is sent.
    val notes = try {
        MemoryProvider.getOrInit { File(context.filesDir, "sovereign_memory.json") }.recallAll().mapTo(HashSet()) {
            it.id }
    } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { return }
    val related = extractionRelated(ChatProject.knownIn(store.working(asked), project).filterNot { it.trashed }, asked,
        notes)
    val ledger = ThreadLedger.of(context)
    val cards = if (chat?.chat.isNullOrEmpty()) emptyList() else topicsOf(context, ledger, project.orEmpty())
    val likes = store.profile().filter { Preferences.isOne(it) && !it.trashed && !it.sensitive }
    val known = (related + likes).distinctBy { it.id }
    val messages = TurnNotes.messages(TurnNotes.Exchange(BackupSecretValues.text(asked),
        BackupSecretValues.text(org.ecangi.agent.iaaa.ReceiptMarks.strip(reply)),
        previous.filter { it.role == "user" }.takeLast(2).map { BackupSecretValues.text(it.content) }), known,
        java.time.LocalDate.now().toString(), cards, chat?.chat.orEmpty())
    val seen = known.associate { it.id to it.updated }
    // The network call holds no memory lock; the result is applied afterwards inside the restore fence, against the
    // memory as it is then (C4 third audit: a delayed result never reverses a deletion, restore or correction).
    val on = permit::holds
    val out = MemorySwitch.whileOn(on) { withContext(StructuredReplyScope()) {
        ModelProviderFactory.create(context, freeFirstChat = true).ask(messages).content
    } } ?: return
    MemoryBackup.changeMemory(context, Unit) {
        if (!on()) return@changeMemory   // he switched memory off while this was waiting for its turn
        val current = facts(context)
        FactExtractor.apply(current, FactExtractor.parse(out, seen.keys), seen, project, asked)
        if (current.refused) MemoryWriteHealth.failed(MemoryWriteHealth.Kind.FACTS)
        keepTopic(context, ledger, TurnNotes.topic(out, asked, cards), chat, question)
    }
}

private fun topicsOf(context: Context, ledger: ThreadLedger, project: String): List<ThreadLedger.Card> {
    val live = org.ecangi.agent.cleanv2.ChatHistoryManager.loadSessions(context).filterNot { it.trashed }.mapTo(
        HashSet()) { it.id }
    return ledger.visible(project).map { it.within(live) }
}

/** The card follows the chat: nothing is kept for a chat he deleted while the note was being written. */
private fun keepTopic(context: Context, ledger: ThreadLedger, note: ThreadLedger.Note?, chat: ChatProject?,
    question: String) {
    if (note == null || chat == null || chat.chat.isEmpty()) return
    val session = org.ecangi.agent.cleanv2.ChatHistoryManager.loadSessions(context).firstOrNull {
        it.id == chat.chat && !it.trashed } ?: return
    val said = session.messages.lastOrNull { it.role == "user" && it.content.contains(question) }?.timestamp ?: 0L
    ledger.keep(note, chat.name.orEmpty(), chat.chat, said)
}


fun DeepMemory.summaryPlan(conversation: List<ChatMessage>, question: String, reply: String, store: SessionSummaries,
                           sessionKey: String? = null): DeepMemory.SummaryPlan? {
    // Mail shown from Gmail is the owner's private data, not something he told Eagle (from Dot's Gmail round, Dec 11
    // 2026).
    val all = conversation.map { it.role to if (it.localConnectorResult) "" else it.content } +
        listOf("user" to question, "assistant" to reply)
    val older = all.dropLast(RECENT)
    if (conversation.isEmpty() || older.isEmpty()) return null
    val k = sessionKey ?: key(conversation)
    val before = if (sessionKey == null) store.get(k) else store.getVerified(k, conversation)
    if (older.size - (before?.covered ?: 0) < SessionSummaries.STEP) return null
    val prefix = if (sessionKey == null) null else ConversationIdentity.fingerprint(conversation, older.size) ?:
        return null
    return DeepMemory.SummaryPlan(k, older.size, before?.text, older.drop(before?.covered ?: 0), prefix)
}

internal suspend fun DeepMemory.summarize(context: Context, previous: List<ChatMessage>, question: String,
    reply: String, sessionKey: String) {
    val permit = currentCoroutineContext()[MemorySwitch.Permit] ?: MemorySwitch.permit(context)
    if (!permit.holds()) return
    val store = summaries(context)
    val plan = summaryPlan(previous, question, reply, store, sessionKey) ?: return
    val out = MemorySwitch.whileOn(permit::holds) {
        // An internal text: the line that names a replacing service belongs above an answer, never in his memory.
        if (cloudExtraction(context)) withContext(StructuredReplyScope()) {
            ModelProviderFactory.create(context, freeFirstChat = true)
                .ask(outboundSummary(plan.before, plan.newer)).content
        }
        else LocalSummary.summarize(plan.before, plan.newer)   // on the phone: the owner's own sentences, nothing invented
    }
    if (!out.isNullOrBlank() && permit.holds()) store.put(plan.key, plan.covered, out, plan.prefix, previous)
}
