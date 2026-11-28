package org.ecangi.agent.iaaa.archive

/**
 * Turns a user's words into a safe FTS5 MATCH expression. Only letters and digits survive (any hyphen, quote,
 * colon, bracket or operator is a separator), each term is quoted, and the terms are ANDed. So no input can
 * change the query's syntax, and "zx-needle" is searched as two terms instead of failing.
 */
object FtsQuery {
    private const val MAX_TERMS = 16
    private val SPLIT = Regex("[^\\p{L}\\p{Nd}]+")

    fun build(text: String): String = text.split(SPLIT)
        .filter { it.isNotEmpty() }
        .distinct()
        .take(MAX_TERMS)
        .joinToString(" ") { "\"$it\"" }
}
