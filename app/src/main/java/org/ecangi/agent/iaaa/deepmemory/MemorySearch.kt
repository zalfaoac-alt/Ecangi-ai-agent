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
    suspend fun corpus(context: Context, memory: org.ecangi.agent.iaaa.SovereignMemory): List<Item> {
        val items = ArrayList<Item>()
        runCatching { memory.recallAll().forEach { items += Item(Kind.NOTE, "${it.key}: ${it.value}", "note:${it.id}") } }
        items += MemoryBackup.stableLocalMemory(context, emptyList()) { stableItems(context) }
        return items
    }

    private fun stableItems(context: Context): List<Item> {
        val items = ArrayList<Item>()
        if (DeepMemory.enabled()) {
            runCatching {
                DeepMemory.facts(context).all().filter { !it.trashed && !it.sensitive && it.status != FactStore.Status.SUPERSEDED }
                    .forEach { items += Item(Kind.FACT, it.text + if (it.status == FactStore.Status.CONFIRMED) "" else " (${it.status.name.lowercase()})", "fact:${it.id}") }
            }
            runCatching {
                val sessions = org.ecangi.agent.cleanv2.ChatHistoryManager.loadSessions(context)
                items += summaryItems(DeepMemory.summaries(context).toJson(), sessions)
                DeepMemory.conversationRows(sessions, emptySet()).forEachIndexed { i, row -> items += Item(Kind.CONVERSATION, row, "chat:$i") }
            }
        }
        runCatching {
            org.ecangi.agent.iaaa.projects.ProjectTools.store(context).all()
                .forEach { items += Item(Kind.PROJECT, org.ecangi.agent.iaaa.projects.ProjectStore.brief(it), "project:${it.id}") }
        }
        runCatching {
            org.ecangi.agent.iaaa.SourceLedger(context.filesDir).list().forEach {
                val day = java.time.Instant.ofEpochSecond(it.fetchedAt).atZone(java.time.ZoneId.systemDefault()).toLocalDate()
                items += Item(Kind.SOURCE, "${it.url} (read $day)", "source:${it.sourceId}")
            }
        }
        return items
    }
}
