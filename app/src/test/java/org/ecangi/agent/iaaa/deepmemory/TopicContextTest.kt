package org.ecangi.agent.iaaa.deepmemory

import org.ecangi.agent.iaaa.deepmemory.ThreadLedger.*
import org.junit.Assert.*
import org.junit.Test

class TopicContextTest {
    private fun card(id: String, title: String, text: String, chat: String, at: Long, done: Boolean = false) =
        Card(id, title, "", at, listOf(Line("l$id", Kind.OPEN, text, chat, at, at, done = done)), mapOf(chat to at))
    private val flat = card("1", "شقة طرابلس", "كم سعر المتر", "a", 10)
    private val trip = card("2", "رحلة إسطنبول", "موعد الطائرة", "b", 20)
    private val car = card("3", "تصليح السيارة", "ثمن البطارية", "c", 30)

    @Test fun theTopicOfThisChatComesFirstAndAnotherOpensByItsWords() {
        val (open, others) = TopicContext.pick("نكمل موضوع الشقة في طرابلس", listOf(flat, trip, car), "b")
        assertEquals(listOf("2", "1"), open.map { it.id }); assertEquals(listOf("3"), others.map { it.id })
        val block = TopicContext.block("مرحبا", listOf(flat, trip, car), "b")!!
        assertTrue(block.contains("still open: موعد الطائرة")); assertTrue(block.contains("«تصليح السيارة»")); assertFalse(block.contains("ثمن البطارية"))
    }

    @Test fun nothingToShowIsNothing() {
        assertNull(TopicContext.block("x", emptyList(), "a"))
        assertNull(TopicContext.block("x", listOf(flat.within(emptySet())), "a"))
        assertTrue(TopicContext.text(card("4", "t", "x", "a", 1, done = true)).contains("now settled"))
    }
}
