package org.ecangi.agent.iaaa.deepmemory

import org.ecangi.agent.cleanv2.ChatSession
import org.ecangi.agent.cleanv2.components.ChatMessage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Stand-in with the contract of the SQLCipher index: rows once, marks with them, word-matching search. */
class FakeArchive : ArchiveIndex {
    val rows = linkedMapOf<String, String>()
    val marks = HashMap<String, Long>()
    var adds = 0
    override fun marks(): Map<String, Long> = HashMap(marks)
    override fun add(rows: List<ArchiveIndex.Row>, marks: Map<String, Long>) {
        adds++; rows.forEach { this.rows.putIfAbsent(it.ref, it.text) }; this.marks.putAll(marks)
    }
    override fun search(match: String, limit: Int): List<ArchiveIndex.Row> {
        val words = Regex("\"([^\"]*)\"").findAll(match).map { it.groupValues[1] }.toSet()
        return rows.filter { (_, t) -> ArchiveQuery.words(t).any { it in words } }.entries.take(limit)
            .map { ArchiveIndex.Row(it.key, it.value) }
    }
    override fun count(): Long = rows.size.toLong()
    override fun remove(session: String) { rows.keys.removeAll { it.startsWith("chat:$session:") };
        marks.remove(session) }
    override fun docFrequency(words: List<String>): Map<String, Long> =
        words.associateWith { w -> rows.values.count { w in ArchiveQuery.words(it) }.toLong() }
}

class ArchiveSearchTest {
    private fun chat(id: String, vararg pairs: Pair<String, Long>, trashed: Boolean = false): ChatSession {
        val messages = pairs.flatMap { (text, t) ->
            listOf(ChatMessage("user", text, t), ChatMessage("assistant", "noted $text", t + 1))
        }
        return ChatSession(id, "t", messages, messages.last().timestamp, trashed = trashed)
    }

    @Test fun matchQuotesEveryWordAndIsNullWithoutWords() {
        assertEquals("\"quasar\" OR \"nebula\"", ArchiveQuery.match("the quasar and nebula"))
        assertNull(ArchiveQuery.match("the of and"))
        assertEquals("\"bcd\"", ArchiveQuery.match("a\"bcd"))
    }

    @Test fun sessionsAreIndexedOnceAndOnlyNewRowsAfterwards() {
        val index = FakeArchive()
        val one = chat("c1", "quasar budget" to 10L, "nebula trip" to 20L)
        assertTrue(ArchiveSearch.sync(listOf(one), index))
        assertEquals(2L, index.count())
        assertEquals(20L, index.marks["c1"])
        val adds = index.adds
        assertTrue(ArchiveSearch.sync(listOf(one), index))
        assertEquals(adds, index.adds)
        val more = chat("c1", "quasar budget" to 10L, "nebula trip" to 20L, "orion visa" to 30L)
        assertTrue(ArchiveSearch.sync(listOf(more), index))
        assertEquals(3L, index.count())
    }

    @Test fun pastReturnsTheMatchingRowWithItsReferenceAndSkipsTrashedAndCurrent() {
        val index = FakeArchive()
        val live = chat("live", "quasar budget meeting" to 10L)
        val gone = chat("gone", "quasar secret plan" to 30L, trashed = true)
        val current = chat("now", "quasar today" to 50L)
        val filler = chat("fill", *(1..30).map { "filler$it text" to (100L + it * 10) }.toTypedArray())
        val out = ArchiveSearch.past(listOf(live, gone, current, filler), "quasar budget", setOf(50L), index)!!
        assertEquals(1, out.size)
        assertTrue(out[0].contains("quasar budget meeting"))
        assertTrue(out[0].endsWith("[chat:live:10]"))
        assertFalse(out.any { it.contains("secret") || it.contains("today") })
        assertEquals(emptyList<String>(), ArchiveSearch.past(listOf(live), "the of", emptySet(), index))
        assertEquals(emptyList<String>(), ArchiveSearch.past(listOf(live), "zebra", emptySet(), index))
    }

    /** CHT-07/11: rows of a deleted chat, or of a message he edited, are not quoted even before they leave the index.
     * */
    @Test fun rowsNoLongerInAChatAreNotQuotedAndRemovalForgetsThem() {
        val index = FakeArchive()
        val filler = chat("fill", *(1..30).map { "filler$it text" to (100L + it * 10) }.toTypedArray())
        val old = chat("c1", "quasar budget" to 10L)
        val other = chat("c11", "quasar garden" to 40L)
        assertEquals(1, ArchiveSearch.past(listOf(old, filler), "quasar budget", emptySet(), index)!!.size)
        val edited = chat("c1", "nebula trip" to 11L)
        assertEquals(emptyList<String>(), ArchiveSearch.past(listOf(edited, filler), "quasar budget", emptySet(),
            index))
        ArchiveSearch.sync(listOf(other), index)
        index.remove("c1")
        assertFalse(index.rows.keys.any { it.startsWith("chat:c1:") } || "c1" in index.marks)
        assertTrue(index.rows.keys.any { it.startsWith("chat:c11:") })
    }

    @Test fun aLastQuestionWithoutAReplyIsIndexedOnlyOnceItIsAnswered() {
        val index = FakeArchive()
        val open = ChatSession("c", "t", listOf(ChatMessage("user", "quasar one", 1), ChatMessage("assistant", "ok", 2),
            ChatMessage("user", "orion two", 3)), 3)
        assertTrue(ArchiveSearch.sync(listOf(open), index))
        assertEquals(1L, index.count())
        val answered = ChatSession("c", "t", open.messages + ChatMessage("assistant", "done", 4), 4)
        assertTrue(ArchiveSearch.sync(listOf(answered), index))
        assertEquals(2L, index.count())
    }

    @Test fun anIncompleteIndexAnswersNullSoTheFullScanIsUsed() {
        val index = FakeArchive()
        val big = (1..5).map { s -> chat("s$s", *(1..1200).map { "word$it extra" to (it * 10L) }.toTypedArray()) }
        assertNull(ArchiveSearch.past(big, "word5", emptySet(), index))
        var guard = 0
        while (ArchiveSearch.past(big, "word5", emptySet(), index) == null && guard++ < 10) Unit
        assertNotNull(ArchiveSearch.past(big, "word5", emptySet(), index))
    }

    @Test fun pastConversationsFallsBackToTheFullScanWhenTheIndexFails() {
        val broken = object : ArchiveIndex {
            override fun marks(): Map<String, Long> = error("closed")
            override fun add(rows: List<ArchiveIndex.Row>, marks: Map<String, Long>) = error("closed")
            override fun search(match: String, limit: Int): List<ArchiveIndex.Row> = error("closed")
            override fun count(): Long = 0
            override fun remove(session: String) = error("closed")
            override fun docFrequency(words: List<String>): Map<String, Long> = error("closed")
        }
        val filler = chat("fill", *(1..30).map { "filler$it text" to (100L + it * 10) }.toTypedArray())
        val sessions = listOf(chat("live", "quasar budget meeting" to 10L), filler)
        val viaScan = DeepMemory.pastConversations(sessions, "quasar budget", emptyList())
        assertEquals(viaScan, DeepMemory.pastConversations(sessions, "quasar budget", emptyList(), broken))
        assertTrue(viaScan.isNotEmpty())
    }
}
