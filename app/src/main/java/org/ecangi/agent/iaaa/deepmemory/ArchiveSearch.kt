package org.ecangi.agent.iaaa.deepmemory

import org.ecangi.agent.cleanv2.ChatSession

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
            val fresh = rowsOf(session, emptySet(), after, completeOnly = true)
            if (rows.isNotEmpty() && rows.size + fresh.size > BATCH_ROWS) complete = false
            else if (fresh.isNotEmpty()) {
                fresh.forEach { rows += ArchiveIndex.Row(it.first, it.second) }
                moved[session.id] = fresh.maxOf { timeOf(it.first) }
            }
        }
        if (rows.isNotEmpty()) index.add(rows, moved)
        return complete
    }

    /**
     * The rows of past conversations that answer [question], formatted as the full scan formats them; null when the
     * index is not complete yet (nothing is guessed from a partial index).
     */
    fun past(sessions: List<ChatSession>, question: String, current: Set<Long>, index: ArchiveIndex): List<String>? =
        if (!sync(sessions, index)) null
        else ArchiveQuery.match(question)?.let { answer(sessions, question, current, index, it) } ?: emptyList()

    private fun answer(sessions: List<ChatSession>, question: String, current: Set<Long>, index: ArchiveIndex,
                       match: String): List<String> {
        // Only what the chats hold now: a row of a deleted chat, or of a message he edited, is not quoted.
        val live = sessions.filterNot { it.trashed }
            .flatMapTo(HashSet()) { s -> s.messages.filter { it.role == "user" }.map { "chat:${s.id}:${it.timestamp}" } }
        val found = index.search(match, CANDIDATES).filter { it.ref in live && timeOf(it.ref) !in current }
        val rows = found.map { it.text }
        val ranked = TextIndex.rank(question, rows, DeepMemory.PAST_SNIPPETS, index.count(),
            index.docFrequency(ArchiveQuery.words(question)))
        val best = ranked.firstOrNull()?.second
        return if (best == null) emptyList() else ranked.filter { it.second >= best * KEEP_RATIO && it.second >= MIN_SCORE }
            .map { rows[it.first] + " [" + found[it.first].ref + "]" }
    }

    /** One conversation's rows for the owner's messages after time [after] (the index adds only what is new). */
    internal fun rowsOf(session: ChatSession, current: Set<Long>, after: Long,
                        completeOnly: Boolean): List<Pair<String, String>> =
        if (session.trashed) emptyList() else session.messages.windowed(2, 1, partialWindows = true)
            .filter { it[0].role == "user" && it[0].timestamp !in current && it[0].timestamp > after &&
                !(completeOnly && it.size < 2) }
            .map { pair ->
                val date = java.time.Instant.ofEpochMilli(pair[0].timestamp).atZone(java.time.ZoneId.systemDefault())
                    .toLocalDate()
                val reply = pair.getOrNull(1)?.takeIf { it.role == "assistant" && !it.localConnectorResult }
                    ?.content.orEmpty()
                // C4-AUD-02: a secret the owner typed in a chat is never quoted back to the model.
                val owner = SecretFilter.mask(pair[0].content).take(ROW_CHARS)
                val answer = SecretFilter.mask(reply).take(ROW_CHARS)
                "chat:${session.id}:${pair[0].timestamp}" to "[$date] Owner: $owner | Eagle: $answer"
            }

    private const val ROW_CHARS = 300
}
