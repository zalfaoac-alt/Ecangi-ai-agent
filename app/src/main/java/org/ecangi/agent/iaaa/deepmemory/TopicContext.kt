package org.ecangi.agent.iaaa.deepmemory

import java.time.Instant
import java.time.ZoneId

/** Which topic cards the mind reads before it answers, and how they are written for it. Pure. */
internal object TopicContext {
    private const val MATCHING = 3

    /** One card in words, each line with its kind, its date and where it came from. */
    fun text(card: ThreadLedger.Card, zone: ZoneId = ZoneId.systemDefault()): String = buildString {
        append("TOPIC «${card.title}» [topic:${card.id}]")
        ThreadLedger.Kind.entries.forEach { kind ->
            card.lines.filter { it.kind == kind }.forEach { l ->
                val day = Instant.ofEpochMilli(maxOf(l.at, l.message)).atZone(zone).toLocalDate()
                append("\n- ${label(kind, l.done)}: ${l.text} [line:${l.id} · $day${if (l.his) " · written by the owner" else ""}]")
            }
        }
    }

    private fun label(kind: ThreadLedger.Kind, done: Boolean) = when (kind) {
        ThreadLedger.Kind.GOAL -> "goal"
        ThreadLedger.Kind.SETTLED -> "established"
        ThreadLedger.Kind.DECISION -> "decided"
        ThreadLedger.Kind.CORRECTION -> "he corrected"
        ThreadLedger.Kind.OPEN -> if (done) "was open, now settled" else "still open"
        ThreadLedger.Kind.FAILED -> "tried and failed"
    }

    /**
     * The topic this chat is on, then the topics his words match; the others by name only, so he can jump to any of
     * them.
     */
    fun pick(question: String, cards: List<ThreadLedger.Card>, chat: String): Pair<List<ThreadLedger.Card>,
        List<ThreadLedger.Card>> {
        val byDate = cards.filter { it.lines.isNotEmpty() }.sortedByDescending { it.updated }
        val current = byDate.filter { chat.isNotEmpty() && chat in it.chats }.maxByOrNull { it.chats.getValue(chat) }
        val matching = HybridRetriever.rank(question, byDate.map { c -> c.title + " " + c.lines.joinToString(" ") {
            it.text } }, MATCHING)
            .map { byDate[it] }
        val open = (listOfNotNull(current) + matching).distinctBy { it.id }
        return open to byDate.filterNot { c -> open.any { it.id == c.id } }
    }

    /** null when there is nothing to show. */
    fun block(question: String, cards: List<ThreadLedger.Card>, chat: String): String? {
        val (open, others) = pick(question, cards, chat)
        if (open.isEmpty() && others.isEmpty()) return null
        return buildString {
            append("TOPIC CARDS (where each subject stands between you and the owner; continue from here, do not " +
                "start again, " +
                "and do not repeat what failed; the app itself writes what he decides into them, no tool is needed):")
            open.forEach { append("\n" + text(it)) }
            if (others.isNotEmpty()) append("\nOther topics (call recall with the name to open one): " +
                others.joinToString(" · ") { "«${it.title}»" })
        }
    }
}
