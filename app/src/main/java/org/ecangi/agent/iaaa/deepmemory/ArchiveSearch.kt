package org.ecangi.agent.iaaa.deepmemory

import org.ecangi.agent.cleanv2.ChatSession
import org.ecangi.agent.cleanv2.components.ChatMessage

/**
 * Past-conversation recall through the archive index: new rows are indexed once, a question reads only the
 * candidate rows the index returns, and those are ranked with the same BM25 and thresholds as the full scan
 * (with the whole corpus's word statistics, so the scores mean the same).
 */
object ArchiveSearch {
    private const val CANDIDATES = 300
    private const val BATCH_ROWS = 4000
    private const val KEEP_RATIO = 0.5
    private const val MIN_SCORE = 1.0

    private fun timeOf(ref: String): Long = ref.substringAfterLast(':').toLongOrNull() ?: Long.MIN_VALUE

    /** Indexes what is new (at most one batch per call). True when the index is now complete for these sessions. */
    internal fun sync(sessions: List<ChatSession>, index: ArchiveIndex): Boolean {
        val marks = index.marks()
        val rows = ArrayList<ArchiveIndex.Row>()
        val moved = HashMap<String, Long>()
        var complete = true
        for (session in sessions) {
            val after = marks[session.id] ?: Long.MIN_VALUE
            val fresh = rowsOf(session, emptySet(), after, completeOnly = true).sortedBy { timeOf(it.first) }
            // A timestamp cursor cannot distinguish two distinct rows with one reference. Keep the source scan
            // authoritative for such a session; do not advance a cursor that would silently skip an occurrence.
            if (fresh.map { it.first }.toSet().size != fresh.size) { complete = false; continue }
            val remaining = BATCH_ROWS - rows.size
            if (fresh.size > remaining) complete = false
            val bounded = fresh.take(remaining)
            val accepted = if (bounded.size < fresh.size && bounded.isNotEmpty()) {
                val cutoff = timeOf(fresh[bounded.size].first)
                bounded.takeWhile { timeOf(it.first) < cutoff }
            } else bounded
            if (accepted.isNotEmpty()) {
                accepted.forEach { rows += ArchiveIndex.Row(it.first, it.second) }
                moved[session.id] = accepted.last().let { timeOf(it.first) }
            }
        }
        if (rows.isNotEmpty()) index.add(rows, moved)
        return complete
    }

    /**
     * The rows of past conversations that answer [question], formatted as the full scan formats them; null when the
     * index is not complete yet (nothing is guessed from a partial index).
     */
    fun past(sessions: List<ChatSession>, question: String, current: Set<Long>, index: ArchiveIndex): List<String>? {
        if (!sync(sessions, index)) return null
        val match = ArchiveQuery.match(question) ?: return emptyList()
        return answer(sessions, question, current, index, match)
    }

    private fun answer(sessions: List<ChatSession>, question: String, current: Set<Long>, index: ArchiveIndex,
                       match: String): List<String> {
        // References establish scope, but not bytes. Edited or restored messages may retain timestamps.
        val live = HashMap<String, Pair<ChatSession, Int>>()
        val ambiguous = HashSet<String>()
        sessions.filterNot { it.trashed }.forEach { session ->
            session.messages.forEachIndexed { position, m ->
                if (m.role == "user" && m.timestamp !in current) {
                    val ref = "chat:${session.id}:${m.timestamp}"
                    if (live.put(ref, session to position) != null) ambiguous += ref
                }
            }
        }
        val candidates = index.search(match, CANDIDATES)
        val found = candidates.filter { it.ref in live }
        val stale = found.any { row ->
            val (session, position) = live.getValue(row.ref)
            row.ref in ambiguous || rowOf(session, session.messages.subList(position, minOf(position + 2, session.messages.size))).second != row.text
        }
        // Filtering a full candidate window after retrieval can hide a relevant in-scope result. The bounded index
        // cannot certify completeness then; rank the authoritative scoped rows rather than returning false absence.
        if (stale || candidates.size >= CANDIDATES && found.size < candidates.size || candidates.isEmpty())
            return rank(question, sessions.flatMap { rowsOf(it, current, Long.MIN_VALUE, completeOnly = false) })
        val ranked = TextIndex.rank(question, found.map { it.text }, DeepMemory.PAST_SNIPPETS, index.count(),
            index.docFrequency(ArchiveQuery.words(question)))
        val best = ranked.firstOrNull()?.second
        return if (best == null) emptyList() else ranked.filter { it.second >= best * KEEP_RATIO && it.second >= MIN_SCORE }
            .map { found[it.first].text + " [" + found[it.first].ref + "]" }
    }

    private fun rank(question: String, authoritative: List<Pair<String, String>>): List<String> {
        val ranked = TextIndex.rank(question, authoritative.map { it.second }, DeepMemory.PAST_SNIPPETS)
        val best = ranked.firstOrNull()?.second ?: return emptyList()
        return ranked.filter { it.second >= best * KEEP_RATIO && it.second >= MIN_SCORE }
            .map { authoritative[it.first].let { (ref, text) -> "$text [$ref]" } }
    }

    /** One conversation's rows for the owner's messages after time [after] (the index adds only what is new). */
    internal fun rowsOf(session: ChatSession, current: Set<Long>, after: Long,
                        completeOnly: Boolean): List<Pair<String, String>> =
        if (session.trashed) emptyList() else session.messages.windowed(2, 1, partialWindows = true)
            .filter { it[0].role == "user" && it[0].timestamp !in current && it[0].timestamp > after &&
                !(completeOnly && it.size < 2) }
            .map { pair -> rowOf(session, pair) }

    private fun rowOf(session: ChatSession, pair: List<ChatMessage>): Pair<String, String> {
        val date = java.time.Instant.ofEpochMilli(pair[0].timestamp).atZone(java.time.ZoneId.systemDefault()).toLocalDate()
        val reply = pair.getOrNull(1)?.takeIf { it.role == "assistant" && !it.localConnectorResult }?.content.orEmpty()
        // A secret the owner typed in a chat is never quoted back to the model.
        val owner = SecretFilter.mask(pair[0].content).take(ROW_CHARS)
        val answer = SecretFilter.mask(reply).take(ROW_CHARS)
        return "chat:${session.id}:${pair[0].timestamp}" to "[$date] Owner: $owner | Eagle: $answer"
    }

    private const val ROW_CHARS = 300
}
