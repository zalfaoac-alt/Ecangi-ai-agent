package org.ecangi.agent.iaaa.deepmemory

import android.content.Context
import org.ecangi.agent.cleanv2.ChatSession
import org.ecangi.agent.cleanv2.components.ChatMessage
import org.ecangi.agent.iaaa.SovereignMemory
import java.io.File

// DeepMemory's conversation recall, note derivation and saved-note ranking (split from DeepMemory.kt, same behaviour).

/**
 * The whole saved conversation [previous] belongs to, up to its last message. The chat passes only its latest
 * messages: summarising that window gave every turn a new key (a new 2-message summary each time, never
 * accumulated). With the whole conversation the key is its first message and the summary grows step by step.
 * Falls back to [previous] when the conversation is not saved or is in the trash.
 */
fun DeepMemory.conversationOf(sessions: List<ChatSession>, previous: List<ChatMessage>): List<ChatMessage> {
    if (previous.isEmpty()) return previous
    val first = previous.first().timestamp
    val last = previous.last().timestamp
    val session = sessions.firstOrNull { s -> !s.trashed && s.messages.any { it.timestamp == first } } ?: return previous
    val end = session.messages.indexOfLast { it.timestamp == last }
    // Same messages, matched by their time (on-screen copies may carry fields saved differently).
    val upTo = if (end >= 0) session.messages.subList(0, end + 1) else return previous
    // The window is the end of the chat, after a few older messages that brought a file: those stand before it, in order.
    val times = upTo.map { it.timestamp }
    val window = previous.map { it.timestamp }
    val near = window.indices.first { times.takeLast(window.size - it) == window.drop(it) }
    val older = window.take(near)
    val trusted = window.size - near >= minOf(DeepMemory.RECENT, window.size) && times.filter { it in older.toSet() } == older
    return if (trusted) upTo else previous
}

internal fun DeepMemory.pastConversations(sessions: List<ChatSession>, question: String, previous: List<ChatMessage>,
                                          index: ArchiveIndex? = null): List<String> =
    // Archive index first: same ranking on the candidate rows. A failure, or an index still being built, falls back
    // to the full scan, which stays the authority.
    index?.let { archive ->
        runCatching { ArchiveSearch.past(sessions, question, previous.map { it.timestamp }.toSet(), archive) }.getOrNull()
    } ?: run {
        val refs = conversationRefs(sessions, previous.map { it.timestamp }.toSet())
        val rows = refs.map { it.second }
        val ranked = TextIndex.rank(question, rows, PAST_SNIPPETS)
        val best = ranked.firstOrNull()?.second
        // C3-AUD-05: each excerpt names its conversation and message (stable ids), not a position in a list.
        if (best == null) emptyList()
        else ranked.filter { it.second >= best * 0.5 && it.second >= 1.0 }
            .map { rows[it.first] + " [" + refs[it.first].first + "]" }
    }

/**
 * Saved notes relevant to [question], under the same rules as facts: a secret (password, code, card number) never
 * enters the context; a sensitive note (money, health…) only when the question is about it (relevance ranking).
 */
fun DeepMemory.contextNotes(question: String, notes: List<String>): List<String> =
    MemorySearch.search(question, notes.filterNot { SecretFilter.isSecret(it) }
        .mapIndexed { i, n -> MemorySearch.Item(MemorySearch.Kind.NOTE, n, "note:$i") }, NOTES).map { it.text }

/** One searchable line per owner question and Eagle's reply, from every chat not in the trash. */
fun DeepMemory.conversationRows(sessions: List<ChatSession>, current: Set<Long>): List<String> = conversationRefs(sessions, current).map { it.second }

/** The same rows with their stable reference: "chat:<conversation id>:<time of the owner's message>". */
fun DeepMemory.conversationRefs(sessions: List<ChatSession>, current: Set<Long>): List<Pair<String, String>> =
    sessions.filterNot { it.trashed }.flatMap { ArchiveSearch.rowsOf(it, current, Long.MIN_VALUE, completeOnly = false) }

internal suspend fun DeepMemory.migrateOldNotes(context: Context, memory: SovereignMemory) {
    val flag = File(context.filesDir, "deepmemory/migrated")
    if (!facts(context).healthy()) return   // try again when memory opens
    if (!flag.exists()) {
        // C4-AUD-03: each migrated fact keeps the stable id of the note it came from.
        // C4-AUD-02: a note that still holds a secret in clear is never copied into facts.
        val saved = memory.recallAll().filterNot { SovereignMemory.holdsSecret(it) }.all { facts(context).add("${it.key}: ${it.value}", FactStore.Kind.FACT, source = "notes",
            status = FactStore.Status.CONFIRMED, origin = "note:${it.id}") != null }  // notes the owner asked to remember
        if (saved) { flag.parentFile?.mkdirs(); flag.writeText("1") }   // otherwise tried again next time (duplicates are merged)
    }
    // Facts migrated before origins existed get their note's id once (matched on the exact migrated text).
    val linked = File(context.filesDir, "deepmemory/origins-linked")
    if (flag.exists() && !linked.exists()) {
        val notes = memory.recallAll() + memory.trashed()
        val byText = notes.associateBy { "${it.key}: ${it.value}" }
        val store = facts(context)
        linkOnce(store, store.all(includeTrashed = true).mapNotNull { f -> byText[f.text]?.let { f.id to "note:${it.id}" } }.toMap(), linked)
    }
}

/**
 * C4-AUD-09: links the facts to their notes and records the migration as complete only when that is durable: a failed
 * write (or an unreadable store) returns null and writes no marker, so the next start retries; an unchanged store
 * (nothing left to link) is complete. Returns the number of facts linked, or null when not durable.
 */
internal fun linkOnce(store: FactStore, origins: Map<String, String>, marker: File): Int? {
    val linked = store.linkOrigins(origins) ?: return null
    marker.parentFile?.mkdirs()
    marker.writeText("1")
    return linked
}

/**
 * C4-AUD-06/08: the facts a model may see for [question] when it extracts memory: never a secret, never a trashed or
 * superseded record, never a fact whose note is gone (DeepMemory.withoutOrphans), never a restricted record unless the
 * question ranks it.
 */
internal fun extractionRelated(all: List<FactStore.Fact>, question: String, activeNotes: Set<String>?): List<FactStore.Fact> {
    val live = DeepMemory.withoutOrphans(all, activeNotes).filter {
        !it.trashed && it.status != FactStore.Status.SUPERSEDED && !SecretFilter.isSecret(it.text)
    }
    val open = DeepMemory.disclosableIds(live, question)
    val usable = live.filter { it.id in open }
    return TextIndex.rank(question, usable.map { it.text }, 15).map { usable[it.first] }
}

/** C4-AUD-08: the summary input sent to a provider, with the secrets removed from the earlier summary and each message. */
internal fun outboundSummary(before: String?, newer: List<Pair<String, String>>): org.json.JSONArray =
    SessionSummaries.messages(before?.let { BackupSecretValues.text(it) }, newer.map { (role, text) ->
        role to BackupSecretValues.text(org.ecangi.agent.iaaa.ReceiptMarks.strip(text)) })

/**
 * C4-AUD-03: a fact derived from a note is used only while that note is in memory. Trashed (or deleted) notes take
 * their derived facts out of every read — the turn, search, the turn brief — whatever a backup, a stale write or a
 * cache brings back; restoring the note from the trash brings them back. Independent facts are untouched.
 * [activeNotes] null = the notes could not be read: derived facts are left out.
 */
fun DeepMemory.withoutOrphans(facts: List<FactStore.Fact>, activeNotes: Set<String>?): List<FactStore.Fact> =
    facts.filter { f -> !f.origin.startsWith("note:") || (activeNotes != null && f.origin.removePrefix("note:") in activeNotes) }

