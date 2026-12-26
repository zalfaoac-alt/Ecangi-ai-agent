package org.ecangi.agent.iaaa.metacog

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AnswerKeyTest {
    @Test fun `one number written differently is one answer`() {
        listOf("42", " 42.0 ", "٤٢", "42.").forEach { assertEquals(it, "#42", AnswerKey.of(it)) }
        assertEquals(AnswerKey.of("1,234,567"), AnswerKey.of("1234567"))
        assertEquals("#0", AnswerKey.of("0.00"))
    }

    @Test fun `sign, unit and percent keep answers apart`() {
        val keys = listOf("5", "-5", "5 kg", "5 m", "5%", "0.5").map { AnswerKey.of(it) }
        assertEquals(keys.size, keys.toSet().size)
    }

    @Test fun `words are compared without case or punctuation, in any script`() {
        assertEquals(AnswerKey.of("Yes."), AnswerKey.of("yes"))
        assertEquals(AnswerKey.of("بيروت"), AnswerKey.of("«بيروت»"))
        assertNotEquals(AnswerKey.of("A before B"), AnswerKey.of("B before A"))
    }

    @Test fun `nothing is not an answer`() { listOf("", "  ", "...").forEach { assertNull(AnswerKey.of(it)) } }
}
