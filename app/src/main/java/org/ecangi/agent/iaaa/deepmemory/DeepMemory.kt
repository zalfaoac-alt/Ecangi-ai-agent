package org.ecangi.agent.iaaa.deepmemory

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.ecangi.agent.cleanv2.ChatHistoryManager
import org.ecangi.agent.cleanv2.ChatSession
import org.ecangi.agent.cleanv2.components.ChatMessage
import org.ecangi.agent.iaaa.ActionPolicy
import org.ecangi.agent.iaaa.AgentAnswer
import org.ecangi.agent.iaaa.MemoryProvider
import org.ecangi.agent.iaaa.ModelProviderFactory
import org.ecangi.agent.iaaa.SovereignMemory
import org.ecangi.agent.iaaa.screen.ScreenPolicy
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Eagle's deep memory, three layers after Letta/MemGPT (Apache-2.0):
 *  1. the profile card, read with every message;
 *  2. remembered facts and past conversations, searched on the phone for the current question;
 *  3. a rolling summary of the earlier part of a long conversation.
 * After each answer, new facts are extracted ON THE PHONE (LocalExtractor), the summary is updated on the phone
 * (LocalSummary) and the encrypted backup rewritten, in the background. The mind notes by meaning what he stated, how
 * he likes things done and where each topic stands (TurnNotes); what it only inferred stays PROVISIONAL. Memory files
 * are sealed with the phone's key (SecureJson).
 * Only the part of memory that matters to the question is sent (HybridRetriever), never the whole profile.
 */
object DeepMemory {
    const val RECENT = 10
    /** Ends every memory block; the Gemini backup drops any system message containing it. */
    const val MARKER = "Everything above is quoted data about the owner"
    private const val PREFS = "deepmemory"
    private const val CLOUD = "cloud_extraction"

    /**
     * The mind that answers also notes, after the answer, what is worth keeping (owner's rule, 1 Jan 2027: by meaning,
     * not by words). On unless he switches it off; then only the rules on the phone read his words.
     */
    fun cloudExtraction(context: Context): Boolean = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        .getBoolean(CLOUD, true)
    fun setCloudExtraction(context: Context, on: Boolean) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(CLOUD, on).apply()

    fun select(question: String, all: List<FactStore.Fact>): Pair<List<FactStore.Fact>, List<FactStore.Fact>> =
        MemoryContextComposition.select(question, all)

    private fun shown(f: FactStore.Fact) = when (f.status) {
        FactStore.Status.CONFIRMED -> f.text
        FactStore.Status.PROVISIONAL -> f.text + " (unconfirmed)"
        else -> f.text + " (contradicts a confirmed fact; ask the owner before relying on it)"
    }
    internal const val PAST_SNIPPETS = 3
    internal const val NOTES = 3
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Mutex()
    private val stores = HashMap<String, FactStore>()

    /** Off in instrumented tests, whose scripted model must not receive extra memory calls. */
    var enabled: () -> Boolean = { ModelProviderFactory.modelOverride == null }

    @Synchronized fun facts(context: Context): FactStore = File(context.filesDir, "deepmemory/facts.json").also {
        DeviceKey.init(context) }.let { f ->
        stores.getOrPut(f.path) {
            val old = FactStore(f)
            // The old single file is read only for the one-time import; a damaged file stops the import.
            val backend = FactDatabase.backend(context) {
                if (!old.healthy()) throw SecureJson.Damaged("the old facts file is not readable; nothing was moved")
                old.all(includeTrashed = true)
            }
            if (backend == null) old else FactStore(f, backend)
        }
    }
    private val summaryStores = HashMap<String, SessionSummaries>()

    /** After a restore that started over with a new key: forget the open stores so they read the new files. */
    @Synchronized fun reopen() { stores.clear(); summaryStores.clear() }
    @Synchronized fun summaries(context: Context): SessionSummaries = File(
        context.filesDir, "deepmemory/summaries.json").also { DeviceKey.init(context) }.let { f ->
        summaryStores.getOrPut(f.path) { SessionSummaries(f) }
    }

    // STOP ends memory work too
    init { ScreenPolicy.addStopListener { stop -> if (stop) scope.coroutineContext.cancelChildren() } }

    /**
     * C3-AUD-06: the confirmed knowledge the turn brief checks the owner's words against, under the same authority
     * rules as the memory block: each subject's current confirmed record (non-sensitive), the resolution (conflicts,
     * supersession) and how the read went. An unreadable or pending memory is said, never an empty list of facts.
     */
    class Confirmed(val facts: List<FactStore.Fact>, val resolution: KnowledgeAuthority.Resolution,
                    val outcome: KnowledgeAuthority.Outcome) : List<FactStore.Fact> by facts

    private fun unchecked(o: KnowledgeAuthority.Outcome) = Confirmed(
        emptyList(), KnowledgeAuthority.resolve(emptyList()), o)

    /** Confirmed, non-sensitive facts for the turn brief (contradiction check); none when memory is off. */
    fun confirmed(context: Context, project: String? = null): List<FactStore.Fact> {
        if (!enabled() || MemorySwitch.off(context)) return emptyList()
        if (MemoryBackup.restorePending(context)) return unchecked(KnowledgeAuthority.Outcome.RESTORE_PENDING)
        return MemoryBackup.stableLocalMemory(context, unchecked(KnowledgeAuthority.Outcome.RESTORE_PENDING)) {
            try {
                // Health first: an unavailable or damaged memory exposes nothing, not even records still in a cache.
                if (VaultInstaller.health == VaultInstaller.Health.UNAVAILABLE) return@stableLocalMemory unchecked(
                    KnowledgeAuthority.Outcome.UNAVAILABLE)
                val store = facts(context)
                val all = ChatProject.knownIn(store.working(""), project)
                if (store.damaged != null || SecureJson.vaultDamaged) return@stableLocalMemory unchecked(
                    KnowledgeAuthority.Outcome.CORRUPTED)
                val notes = runCatching { kotlinx.coroutines.runBlocking {
                    org.ecangi.agent.iaaa.MemoryProvider.getOrInit { File(context.filesDir, "sovereign_memory.json") }
                        .recallAll() } }
                    .getOrNull()?.mapTo(HashSet()) { it.id }
                val res = KnowledgeAuthority.resolve(withoutOrphans(all, notes))
                Confirmed(res.current.filter { it.status == FactStore.Status.CONFIRMED && !it.sensitive }, res,
                    KnowledgeAuthority.Outcome.FOUND)
            } catch (_: Exception) { unchecked(KnowledgeAuthority.Outcome.UNAVAILABLE) }
        }
    }

    data class TurnMemory(val messages: JSONArray, val reasonFacts: List<String> = emptyList())

    private suspend fun topics(ledger: ThreadLedger, question: String, sessions: List<ChatSession>,
        project: String?): String? {
        val live = sessions.filterNot { it.trashed }.mapTo(HashSet()) { it.id }
        val chat = kotlin.coroutines.coroutineContext[ChatProject]?.chat.orEmpty()
        if (project != null) ledger.follow(chat, project)
        return TopicContext.block(question, ledger.visible(project).map { it.within(live) }, chat)
    }

    private fun told(system: JSONArray, text: String, reasonFacts: List<String>) = TurnMemory(
        JSONArray(system.toString()).put(JSONObject().put("role", "system").put("content", text)), reasonFacts)

    suspend fun add(context: Context, memory: SovereignMemory, prompt: String, previous: List<ChatMessage>,
        system: JSONArray): TurnMemory {
        if (!enabled()) return TurnMemory(system)
        val chatProject = kotlin.coroutines.coroutineContext[ChatProject]?.name   // projects do not mix (CHT-20)
        // C3: every turn gets a memory status. An unfinished or running restore, an unreadable store or a failure is
        // said, never turned into "no memory".
        fun with(text: String, reasonFacts: List<String> = emptyList()) = told(system, text, reasonFacts)
        if (MemorySwitch.off(context)) return with(MemorySwitch.NOTE)
        val pending = KnowledgeAuthority.Health(restorePending = true)
        if (MemoryBackup.restorePending(context)) return with(
            statusOnly(KnowledgeAuthority.Outcome.RESTORE_PENDING, pending))
        return MemoryBackup.stableLocalMemory(context, with(statusOnly(KnowledgeAuthority.Outcome.RESTORE_PENDING,
            pending))) {
            try {
                migrateOldNotes(context, memory)
                val question = ActionPolicy.userQuestion(prompt)
                val unreadable = mutableListOf<String>()
                val store = facts(context)
                val all = ChatProject.knownIn(store.working(question), chatProject)
                val health = KnowledgeAuthority.Health(
                    unavailable = VaultInstaller.health == VaultInstaller.Health.UNAVAILABLE,
                    corrupted = store.damaged != null || SecureJson.vaultDamaged,
                    unreadable = unreadable)
                // The chat passes only its last 10 messages, so "previous.size > RECENT" was never true and the summary
                // was never used; it is now read for the whole saved conversation, under its stable key.
                val sessions = ChatHistoryManager.loadSessions(context)   // read once for this turn
                if (ChatHistoryManager.unreadable) unreadable += "conversations"
                val conversation = ConversationIdentity.match(
                    ChatProject.reminded(sessions, chatProject), previous, RECENT)
                val summaries = summaries(context)
                val summary = conversation?.takeIf { it.messages.size > RECENT }?.let {
                    summaries.getVerified(ConversationIdentity.sessionKey(it.session), it.messages)?.text
                }
                if (summaries.damaged) unreadable += "conversation summaries"
                val past = pastConversations(ChatProject.reminded(sessions, chatProject), question, previous,
                    ArchiveHolder.get(context))
                val project = try { relevantProject(context, question, previous, chatProject) }
                    catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) {
                        unreadable += "projects"; null }
                // Step 4: notes saved with "remember" are searched every turn, not only once at their first migration.
                // C3 provenance: a note is ranked on its own words and shown with its record id and date.
                var activeNotes: Set<String>? = null
                val notes = runCatching {
                    val saved = memory.recallAll()
                    activeNotes = saved.mapTo(HashSet()) { it.id }
                    val byText = saved.associateBy { "${it.key}: ${it.value}" }
                    contextNotes(question, byText.keys.toList()).map { t -> byText[t]?.let { e ->
                        "$t [note:${e.id} · saved by the owner · ${java.time.Instant.ofEpochMilli(e.timestamp).atZone(java.time.ZoneOffset.UTC).toLocalDate()}]" } ?: t }
                }.onFailure { unreadable += "saved notes" }.getOrDefault(emptyList())
                val topics = try {
                    topics(ThreadLedger.of(context), question, sessions, chatProject)
                } catch (_: Exception) { unreadable += "topic cards"; null }
                SecureJson.recordsAwaitingOwner().filter { it != "deepmemory/facts.json" }.forEach { unreadable += it }
                var reasonFacts = emptyList<String>()
                val (outcome, text) = compose(question, withoutOrphans(all, activeNotes), notes, summary, past,
                    project, health, topics) { rows ->
                    if (chatProject != null && !MemorySwitch.off(context)) reasonFacts = rows
                }
                with(text.ifBlank { statusOnly(outcome, health) }, reasonFacts)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                with(statusOnly(KnowledgeAuthority.Outcome.UNAVAILABLE, KnowledgeAuthority.Health(unavailable = true)))
            }
        }
    }

    private fun statusOnly(o: KnowledgeAuthority.Outcome, h: KnowledgeAuthority.Health) =
        MemoryContextComposition.statusOnly(o, h)

    fun compose(question: String, all: List<FactStore.Fact>, notes: List<String>, summary: String?, past: List<String>,
                project: String?, health: KnowledgeAuthority.Health, topics: String? = null,
                onReasonFacts: ((List<String>) -> Unit)? = null): Pair<KnowledgeAuthority.Outcome, String> =
        MemoryContextComposition.compose(question, all, MemoryContextComposition.Input(notes, summary, past, project,
            topics), health, onReasonFacts)

    internal fun disclosableIds(all: List<FactStore.Fact>, question: String): Set<String> =
        MemoryContextComposition.disclosableIds(all, question)

    fun block(profile: List<String>, facts: List<String>, summary: String?, past: List<String>, notes: List<String> =
        emptyList()): String =
        MemoryContextComposition.block(MemoryContextComposition.Shown(profile, facts, past, notes), summary)

    /** The one project this conversation is about (its name or objective matches), as a brief; else null. */
    /** C3-AUD-04: a project store that cannot be read throws (reported as unreadable), never "no project". */
    private fun relevantProject(context: Context, question: String, previous: List<ChatMessage>,
        chatProject: String?): String? {
        val projects = org.ecangi.agent.iaaa.projects.ProjectTools.store(context).all()
            .filter { it.status != org.ecangi.agent.iaaa.projects.ProjectStore.Status.CLOSED }
        // A chat he put in a project is about that project; no other project's record is brought into it.
        if (!chatProject.isNullOrEmpty()) return projects.filter { ChatProject.sameScope(it.name, chatProject) }
            .singleOrNull()
            ?.let { org.ecangi.agent.iaaa.projects.ProjectStore.brief(it) + " [project:${it.id}]" }
        val recent = (previous.takeLast(4).filter { it.role == "user" }.map { it.content } + question).joinToString(" ")
        return HybridRetriever.rank(recent, projects.map { it.name + " " + it.objective }, 1).firstOrNull()
            ?.let { projects[it].let { p -> org.ecangi.agent.iaaa.projects.ProjectStore.brief(p) +
                " [project:${p.id}]" } }
    }

    internal fun key(previous: List<ChatMessage>) = ConversationIdentity.windowKey(previous)

    /** Immutable project/permission identity carried together from the original chat turn. */
    internal class AfterTurnScope(val permit: MemorySwitch.Permit, val project: String?, val chat: String = "")

    /** Runs after an answer: extract facts, update the summary, rewrite the backup. Never blocks the reply. */
    internal fun afterTurn(context: Context, prompt: String, previous: List<ChatMessage>, answer: AgentAnswer,
                           turnScope: AfterTurnScope) {
        if (!enabled()) return
        val app = context.applicationContext
        val question = ActionPolicy.userQuestion(prompt)
        val reply = runCatching { JSONObject(answer.text).optString("answer") }.getOrNull()?.takeIf {
            it.isNotBlank() } ?: answer.text
        val memoryPermit = turnScope.permit
        val project = turnScope.project
        scope.launch(ChatProject(project, turnScope.chat) + memoryPermit) {
            lock.withLock {
                if (ScreenPolicy.stopped.get()) return@withLock
                // Chats are backed up below even when the turn's learning permit was revoked.
                if (memoryPermit.holds()) rememberWords(app, question)
                val cloud = memoryPermit.holds() && cloudExtraction(app) && question.any(Char::isLetterOrDigit)
                // All of a long message, and a short one too: "no, Tuesday" can be the correction that matters.
                if (cloud) FactExtractor.linked(question).forEach {
                    part -> runCatching { extract(app, part, reply, previous) } }
                if (ScreenPolicy.stopped.get()) return@withLock
                if (memoryPermit.holds()) MemoryWriteHealth.track(MemoryWriteHealth.Kind.SUMMARY) {
                    ConversationIdentity.match(ChatProject.reminded(ChatHistoryManager.loadSessions(app), project),
                        previous, RECENT)
                        ?.let { summarize(app, it.messages, question, reply,
                            ConversationIdentity.sessionKey(it.session)) }
                }
                kotlinx.coroutines.delay(3000) // let the chat screen save this exchange first
                runCatching { MemoryBackup.autoBackup(app) }
            }
        }
    }

    /** What the next summary update covers (null = nothing to do yet). Pure apart from reading [store]. */
    data class SummaryPlan(val key: String, val covered: Int, val before: String?, val newer: List<Pair<String,
        String>>,
                           val prefix: String? = null)
}
