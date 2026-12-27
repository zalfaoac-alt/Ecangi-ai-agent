package org.ecangi.agent.cleanv2.components

import org.ecangi.agent.cleanv2.ChatSession
import org.ecangi.agent.iaaa.deepmemory.TextIndex

/** Where a chat matches what he searched for: a few words around the place, so he knows which chat it is. */
internal object HistorySearch {
    private const val BEFORE = 5
    private const val AFTER = 9
    private val space = Regex("\\s+")

    /** The words around the first place, or null when only the title matches. */
    fun snippet(session: ChatSession, query: String): String? {
        val wanted = TextIndex.normalize(query.trim())
        if (wanted.isEmpty()) return null
        return session.messages.firstNotNullOfOrNull { around(it.content, wanted) }
    }

    private fun around(text: String, wanted: String): String? {
        if (!TextIndex.normalize(text).contains(wanted)) return null
        val words = text.trim().split(space)
        val length = wanted.split(space).size
        val at = words.indices.firstOrNull { start ->
            TextIndex.normalize(words.subList(start, minOf(start + length, words.size)).joinToString(" ")).contains(wanted)
        }
        return if (at == null) words.take(BEFORE + AFTER).joinToString(" ") else cut(words, at, length)
    }

    /** The words at [at], with a few before and after them. */
    private fun cut(words: List<String>, at: Int, length: Int): String {
        val from = maxOf(0, at - BEFORE)
        val to = minOf(words.size, at + length + AFTER)
        return (if (from > 0) "… " else "") + words.subList(from, to).joinToString(" ") + (if (to < words.size) " …" else "")
    }
}
