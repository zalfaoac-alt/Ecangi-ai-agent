package org.ecangi.agent.iaaa.deepmemory

import org.ecangi.agent.iaaa.deepmemory.ThreadLedger.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TopicContextTest {
    private fun card(id: String, title: String, text: String, chat: String, at: Long) =
        Card(id, title, "", at, listOf(Line("l$id", Kind.OPEN, text, chat, at, at)), mapOf(chat to at))
    private val flat = card("1", "شقة طرابلس", "كم سعر المتر", "a", 10)
    private val trip = card("2", "رحلة إسطنبول", "موعد الطائرة", "b", 20)
    private val car = card("3", "تصليح السيارة", "ثمن البطارية", "c", 30)

    @Test fun theTopicOfThisChatComesFirstAndAnotherOpensByItsWords() {
        val (open, others) = TopicContext.pick("نكمل موضوع الشقة في طرابلس", listOf(flat, trip, car), "b")
        assertEquals(listOf("2", "1"), open.map { it.id }); assertEquals(listOf("3"), others.map { it.id })
        val block = TopicContext.block("مرحبا", listOf(flat, trip, car), "b")!!
        assertTrue(block.contains("still open: موعد الطائرة")); assertTrue(block.contains("«تصليح السيارة»"))
        assertFalse(block.contains("ثمن البطارية"))
    }

    @Test fun nothingToShowIsNothing() {
        assertNull(TopicContext.block("x", emptyList(), "a"))
        assertNull(TopicContext.block("x", listOf(flat.within(emptySet())), "a"))
        assertTrue(TopicContext.text(card("4", "t", "x", "a", 1).let { it.copy(lines = it.lines.map { l -> l.copy(done = true) }) }).contains("now settled"))
    }

    /** Dot M23, M25, M27. */
    @Test fun threeMatchingTopicsOpenTheLatestOfThisChatLeadsAndTheDateIsTheLatest() {
        val many = (1..3).map { card("$it", "رحلة إسطنبول $it", "موعد الطائرة", "c$it", it.toLong()) }
        assertEquals(3, TopicContext.pick("موعد رحلة إسطنبول", many, "x").first.size)
        val older = flat.copy(chats = mapOf("z" to 5L)); val newer = trip.copy(chats = mapOf("z" to 9L))
        assertEquals("2", TopicContext.pick("مرحبا", listOf(newer, older), "z").first.first().id)
        val day = 86_400_000L
        val line = Line("l", Kind.OPEN, "x", "a", 10 * day, 2 * day)
        assertTrue("1970-01-11" in TopicContext.text(flat.copy(lines = listOf(line)), java.time.ZoneOffset.UTC))
    }

    /** Dot M24. */
    @Test fun theOtherTopicsAreNamedNewestFirst() =
        assertEquals(listOf("3", "2", "1"), TopicContext.pick("مرحبا", listOf(flat, car, trip), "x")
            .second.map { it.id })
}
