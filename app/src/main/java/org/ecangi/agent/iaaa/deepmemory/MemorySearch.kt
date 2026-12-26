package org.ecangi.agent.iaaa.deepmemory

import android.content.Context

/**
 * Memory unification step 4: ONE search over every kind of memory, so Eagle never looks in one store and misses
 * another. Each kind is ranked on its own (HybridRetriever: exact words, word forms across Arabic/English/French,
 * concepts), then the kinds are interleaved by rank: the best match of every kind that matches at all comes before
 * any second-best. A large store (years of chats) therefore cannot hide a small one (a single saved note).
 */
object MemorySearch {
    enum class Kind { NOTE, FACT, PROJECT, SUMMARY, CONVERSATION, SOURCE }

    data class Item(val kind: Kind, val text: String, val ref: String)
    data class Hit(val kind: Kind, val text: String, val ref: String, val rank: Int)

    /** Pure. Only relevant items (HybridRetriever's floor), at most [limit], fair across kinds. */
    fun search(query: String, items: List<Item>, limit: Int = 8): List<Hit> {
        if (query.isBlank() || items.isEmpty() || limit <= 0) return emptyList()
        val perKind = items.groupBy { it.kind }.mapValues { (_, list) ->
            HybridRetriever.rank(query, list.map { it.text }, limit).map { list[it] }
        }.filterValues { it.isNotEmpty() }
        val out = ArrayList<Hit>()
        var round = 0
        while (out.size < limit && perKind.values.any { it.size > round }) {
            Kind.entries.forEach { kind ->
                val hit = perKind[kind]?.getOrNull(round) ?: return@forEach
                if (out.size < limit) out += Hit(kind, hit.text, hit.ref, round + 1)
            }
            round++
        }
        return out
    }

    /**
     * EAG-013: a summary is a condensed copy of part of one conversation. Its key is the time of the first message of the
     * window it covered (the chat passes its last 10 messages, so the key moves as the chat grows). A summary is searched
     * only when that time belongs to a message of a conversation that is not in the trash: a trashed chat, a chat deleted
     * for good, or a summary whose chat is gone leaves nothing; restoring the chat brings its summaries back.
     */
    fun summaryItems(all: org.json.JSONObject, sessions: List<org.ecangi.agent.cleanv2.ChatSession>): List<Item> {
        val live = sessions.filterNot { it.trashed }.flatMap { s -> s.messages.map { it.timestamp.toString() } }.toSet()
        return all.keys().asSequence().filter { it in live }.mapNotNull { k ->
            // C4-AUD-08: a summary (also one written before the secret rule) shows no secret in clear.
            all.optJSONObject(k)?.optString("text")?.takeIf { it.isNotBlank() }?.let { Item(Kind.SUMMARY, BackupSecretValues.text(it), "summary:$k") }
        }.toList()
    }

    /** Everything Eagle may search, from every store, read during a stable (not restoring) moment. */
    suspend fun corpus(context: Context, memory: org.ecangi.agent.iaaa.SovereignMemory): List<Item> = gather(context, memory).items

    /** C3: what a search found, how it turned out, and which stores could not be read (never a silent empty result). */
    data class Retrieval(val outcome: KnowledgeAuthority.Outcome, val hits: List<Hit>, val unreadable: List<String>,
                         /** C3-AUD-03: the saved notes read inside the same fenced moment as the health check (null = not read). */
                         val notes: List<org.ecangi.agent.iaaa.SovereignMemory.Entry>? = null)

    private class Corpus(val items: List<Item>, val unreadable: List<String>, val pending: Boolean,
                         val facts: List<FactStore.Fact>, val health: KnowledgeAuthority.Health,
                         val resolution: KnowledgeAuthority.Resolution? = null,
                         val notes: List<org.ecangi.agent.iaaa.SovereignMemory.Entry>? = null)

    suspend fun retrieve(context: Context, memory: org.ecangi.agent.iaaa.SovereignMemory, query: String, limit: Int = 8): Retrieval {
        val c = gather(context, memory, query)
        if (c.pending) return Retrieval(KnowledgeAuthority.Outcome.RESTORE_PENDING, emptyList(), c.unreadable)
        if (c.health.unavailable) return Retrieval(KnowledgeAuthority.Outcome.UNAVAILABLE, emptyList(), c.unreadable)
        return rank(query, c.items, c.facts, c.resolution ?: KnowledgeAuthority.resolve(c.facts), c.health, limit).copy(notes = c.notes)
    }

    /**
     * Pure (C3-AUD-01/02): the same authority rules as DeepMemory. A hit on a superseded record returns the record that
     * stands for its subject now; every record that disagrees with a hit is returned with it, beyond [limit]; every fact
     * carries its full id, standing, source and date.
     */
    internal fun rank(query: String, items: List<Item>, facts: List<FactStore.Fact>, res: KnowledgeAuthority.Resolution,
                      health: KnowledgeAuthority.Health, limit: Int = 8): Retrieval {
        val byRef = facts.associateBy { "fact:${it.id}" }
        fun factHit(f: FactStore.Fact, rank: Int, replaced: FactStore.Fact? = null) = Hit(Kind.FACT,
            KnowledgeAuthority.line(f, f.id in res.conflictIds, f.id in res.possible, replaced), "fact:${f.id}", rank)
        val out = ArrayList<Hit>()
        // C4-AUD-06: [facts] are the records this search may disclose; a replacement or a conflict partner outside them
        // is never shown, and its absence is said (UNDISCLOSED), so no other record is taken as the current one.
        val open = facts.mapTo(HashSet()) { it.id }
        var undisclosed = false
        // The replaced record is noted whatever the order of the hits (as DeepMemory.compose does): a current record
        // ranked before its own obsolete value still says which record it replaces.
        val replaced = HashMap<String, FactStore.Fact>()
        search(query, items, limit).forEach { h ->
            val f = byRef[h.ref] ?: run { out += h; return@forEach }
            val now = res.standing(f)
            if (now.id !in open) { undisclosed = true; return@forEach }
            if (now !== f) replaced.putIfAbsent(now.id, f)
            if (out.none { it.ref == "fact:${now.id}" }) out += factHit(now, h.rank)
        }
        out.replaceAll { h -> replaced[h.ref.removePrefix("fact:")]?.takeIf { h.kind == Kind.FACT }
            ?.let { old -> factHit(byRef.getValue(h.ref), h.rank, old) } ?: h }
        out.filter { it.kind == Kind.FACT }.mapNotNull { byRef[it.ref] }.flatMap { res.partners(it) }.filter { it.id in open }.forEach { p ->
            if (out.none { it.ref == "fact:${p.id}" }) out += factHit(p, out.size + 1)
        }
        val shownHealth = if (undisclosed) health.copy(unreadable = health.unreadable + KnowledgeAuthority.UNDISCLOSED) else health
        val shown = out.mapNotNull { byRef[it.ref] }
        val conflicting = shown.any { it.id in res.conflictIds }
        val outcome = KnowledgeAuthority.outcome(shownHealth, shown, conflicting, out.any { it.kind != Kind.FACT })
        return Retrieval(outcome, out, shownHealth.unreadable)
    }

    private suspend fun gather(context: Context, memory: org.ecangi.agent.iaaa.SovereignMemory, query: String = ""): Corpus {
        val chatProject = kotlin.coroutines.coroutineContext[ChatProject]?.name   // a chat in a project searches that project (CHT-20)
        val items = ArrayList<Item>()
        val unreadable = ArrayList<String>()
        if (MemoryBackup.restorePending(context)) return Corpus(emptyList(), unreadable, true, emptyList(), KnowledgeAuthority.Health(restorePending = true))
        // C3-AUD-03: the notes are read inside the shared restore fence, with everything else (no read between a health
        // check and a restore that starts after it).
        return MemoryBackup.stableLocalMemory(context, Corpus(emptyList(), unreadable, true, emptyList(), KnowledgeAuthority.Health(restorePending = true))) {
            var notes: List<org.ecangi.agent.iaaa.SovereignMemory.Entry>? = null
            // C4-AUD-02: an old note holding a secret is never offered to the model.
            runCatching { memory.recallAll().also { notes = it }.filterNot { org.ecangi.agent.iaaa.SovereignMemory.holdsSecret(it) }
                .forEach { items += Item(Kind.NOTE, BackupSecretValues.text("${it.key}: ${it.value}"), "note:${it.id}") } }
                .onFailure { unreadable += "saved notes" }
            val facts = ArrayList<FactStore.Fact>()
            var resolution: KnowledgeAuthority.Resolution? = null
            var corrupted = SecureJson.vaultDamaged
            if (DeepMemory.enabled()) {
                runCatching {
                    val store = DeepMemory.facts(context)
                    val all = ChatProject.foundIn(store.working(query), chatProject).filterNot { it.trashed }
                    if (store.damaged != null) corrupted = true
                    // C3: each subject's Latest Confirmed State, with doubts and unverified records labelled; history and
                    // sensitive records are not offered for search.
                    // History is searchable too; a hit on it resolves to the current record (rank()).
                    // C4-AUD-03: facts derived from a note that is no longer in memory are not searched.
                    val res = KnowledgeAuthority.resolve(DeepMemory.withoutOrphans(all, notes?.mapTo(HashSet()) { it.id })).also { resolution = it }
                    res.searchable.filter { !it.sensitive }.forEach { f ->
                        facts += f
                        items += Item(Kind.FACT, f.text, "fact:${f.id}")
                    }
                }.onFailure { unreadable += "facts" }
                runCatching {
                    val sessions = ChatProject.searched(org.ecangi.agent.cleanv2.ChatHistoryManager.loadSessions(context), chatProject)
                    if (org.ecangi.agent.cleanv2.ChatHistoryManager.unreadable) unreadable += "conversations"
                    val summaries = DeepMemory.summaries(context)
                    items += summaryItems(summaries.toJson(), sessions)
                    if (summaries.damaged) unreadable += "conversation summaries"
                    // C3-AUD-05: a conversation excerpt is referenced by its conversation id and message time.
                    sessions.forEach { chat -> DeepMemory.conversationRefs(listOf(chat), emptySet()).forEach { (ref, row) ->
                        items += Item(Kind.CONVERSATION, ChatProject.labelled(row, chat.project), ref) } }
                }.onFailure { unreadable += "conversations" }
            }
            runCatching {
                org.ecangi.agent.iaaa.projects.ProjectTools.store(context).all()
                    .filter { chatProject.isNullOrEmpty() || ChatProject.same(it.name, chatProject) }
                    .forEach { items += Item(Kind.PROJECT, org.ecangi.agent.iaaa.projects.ProjectStore.brief(it), "project:${it.id}") }
            }.onFailure { unreadable += "projects" }
            runCatching {
                org.ecangi.agent.iaaa.SourceLedger(context.filesDir).list().forEach {
                    val day = java.time.Instant.ofEpochSecond(it.fetchedAt).atZone(java.time.ZoneId.systemDefault()).toLocalDate()
                    items += Item(Kind.SOURCE, "${SecretFilter.mask(it.url)} (read $day)", "source:${it.sourceId}")
                }
            }.onFailure { unreadable += "sources" }
            Corpus(items, unreadable, false, facts, KnowledgeAuthority.Health(
                unavailable = VaultInstaller.health == VaultInstaller.Health.UNAVAILABLE, corrupted = corrupted, unreadable = unreadable),
                resolution ?: KnowledgeAuthority.resolve(facts), notes)
        }
    }
}
