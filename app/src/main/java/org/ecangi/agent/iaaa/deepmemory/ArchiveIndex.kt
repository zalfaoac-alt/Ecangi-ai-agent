package org.ecangi.agent.iaaa.deepmemory

/**
 * The search index of archival memory (conversation rows), the same split every mainstream agent uses: the source of
 * truth stays where it is, and a derived full-text index answers "which rows touch these words" without scanning
 * everything. The index can always be rebuilt from the conversations, so it is never the only copy of anything.
 */
interface ArchiveIndex {
    class Row(val ref: String, val text: String)

    /** Rows already indexed, per conversation, up to this message time. */
    fun marks(): Map<String, Long>

    /** Adds the rows (a row already present is left as it is) and moves the marks, in one transaction. */
    fun add(rows: List<Row>, marks: Map<String, Long>)

    /** At most [limit] rows matching the words of [match] (see [ArchiveQuery]), best first. */
    fun search(match: String, limit: Int): List<Row>

    fun count(): Long

    /** Everything indexed of one conversation; it is indexed again from what the conversation holds then. */
    fun remove(session: String)

    /** In how many indexed rows each word occurs (for ranking with the real corpus statistics). */
    fun docFrequency(words: List<String>): Map<String, Long>
}

/** Turns a question into a full-text query over the same normalised words the index holds. */
object ArchiveQuery {
    private const val MAX_WORDS = 16

    /** Words of [question] as the index sees them (Arabic/English/French normalisation, stop words dropped). */
    fun words(text: String): List<String> = TextIndex.tokens(text).distinct()

    /** FTS5 query: every word quoted (so no word can act as query syntax), joined by OR; null when no word is left. */
    fun match(question: String): String? = words(question).take(MAX_WORDS)
        .takeIf { it.isNotEmpty() }?.joinToString(" OR ") { "\"" + it.replace("\"", "\"\"") + "\"" }
}
