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
            all.optJSONObject(k)?.optString("text")?.takeIf { it.isNotBlank() }?.let { Item(Kind.SUMMARY, it, "summary:$k") }
        }.toList()
    }

    /** Everything Eagle may search, from every store, read during a stable (not restoring) moment. */
    suspend fun corpus(context: Context, memory: org.ecangi.agent.iaaa.SovereignMemory): List<Item> = gather(context, memory).items

    /** C3: what a search found, how it turned out, and which stores could not be read (never a silent empty result). */
    data class Retrieval(val outcome: KnowledgeAuthority.Outcome, val hits: List<Hit>, val unreadable: List<String>)

    private class Corpus(val items: List<Item>, val unreadable: List<String>, val pending: Boolean,
                         val facts: List<FactStore.Fact>, val health: KnowledgeAuthority.Health)

    suspend fun retrieve(context: Context, memory: org.ecangi.agent.iaaa.SovereignMemory, query: String, limit: Int = 8): Retrieval {
        val c = gather(context, memory)
        if (c.pending) return Retrieval(KnowledgeAuthority.Outcome.RESTORE_PENDING, emptyList(), c.unreadable)
        val byRef = c.facts.associateBy { "fact:${it.id}" }
        // Ranked on the record's own words; returned with its provenance (id, standing, date).
        val hits = search(query, c.items, limit).map { h -> byRef[h.ref]?.let { h.copy(text = KnowledgeAuthority.line(it)) } ?: h }
        val facts = hits.mapNotNull { byRef[it.ref] }
        val conflicting = KnowledgeAuthority.resolve(c.facts).conflicts.flatten().any { f -> facts.any { it.id == f.id } }
        val outcome = KnowledgeAuthority.outcome(c.health, facts, conflicting, hits.any { it.kind != Kind.FACT })
        return Retrieval(outcome, hits, c.unreadable)
    }

    private suspend fun gather(context: Context, memory: org.ecangi.agent.iaaa.SovereignMemory): Corpus {
        val items = ArrayList<Item>()
        val unreadable = ArrayList<String>()
        runCatching { memory.recallAll().forEach { items += Item(Kind.NOTE, "${it.key}: ${it.value}", "note:${it.id}") } }
            .onFailure { unreadable += "saved notes" }
        if (MemoryBackup.restorePending(context)) return Corpus(items, unreadable, true, emptyList(), KnowledgeAuthority.Health(restorePending = true))
        return MemoryBackup.stableLocalMemory(context, Corpus(items, unreadable, true, emptyList(), KnowledgeAuthority.Health(restorePending = true))) {
            val facts = ArrayList<FactStore.Fact>()
            var corrupted = SecureJson.vaultDamaged
            if (DeepMemory.enabled()) {
                runCatching {
                    val store = DeepMemory.facts(context)
                    val all = store.all()
                    if (store.damaged != null) corrupted = true
                    // C3: each subject's Latest Confirmed State, with doubts and unverified records labelled; history and
                    // sensitive records are not offered for search.
                    KnowledgeAuthority.resolve(all).current.filter { !it.sensitive }.forEach { f ->
                        facts += f
                        items += Item(Kind.FACT, f.text, "fact:${f.id}")
                    }
                }.onFailure { unreadable += "facts" }
                runCatching {
                    val sessions = org.ecangi.agent.cleanv2.ChatHistoryManager.loadSessions(context)
                    if (org.ecangi.agent.cleanv2.ChatHistoryManager.unreadable) unreadable += "conversations"
                    items += summaryItems(DeepMemory.summaries(context).toJson(), sessions)
                    DeepMemory.conversationRows(sessions, emptySet()).forEachIndexed { i, row -> items += Item(Kind.CONVERSATION, row, "chat:$i") }
                }.onFailure { unreadable += "conversations" }
            }
            runCatching {
                org.ecangi.agent.iaaa.projects.ProjectTools.store(context).all()
                    .forEach { items += Item(Kind.PROJECT, org.ecangi.agent.iaaa.projects.ProjectStore.brief(it), "project:${it.id}") }
            }.onFailure { unreadable += "projects" }
            runCatching {
                org.ecangi.agent.iaaa.SourceLedger(context.filesDir).list().forEach {
                    val day = java.time.Instant.ofEpochSecond(it.fetchedAt).atZone(java.time.ZoneId.systemDefault()).toLocalDate()
                    items += Item(Kind.SOURCE, "${it.url} (read $day)", "source:${it.sourceId}")
                }
            }.onFailure { unreadable += "sources" }
            Corpus(items, unreadable, false, facts, KnowledgeAuthority.Health(
                unavailable = VaultInstaller.health == VaultInstaller.Health.UNAVAILABLE, corrupted = corrupted, unreadable = unreadable))
        }
    }
}
