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

    @Test fun `signs that change the meaning keep answers apart`() {
        val answers = listOf("2 < 3", "2 > 3", "2 = 3", "2 != 3", "8 + 4", "8 - 4", "8 / 4", "8 * 4",
            "(8 + 4) * 2", "8 + (4 * 2)", "x1 = -5", "x1 = 5", "ratio 3:2", "ratio 3 2",
            "about 1.5 kg", "about 15 kg", "5! ways", "5 ways", "!true", "true",
            "¬ready", "ready", "–5 m high", "5 m high", "x-y", "x y", "f'(x) = 2", "f(x) = 2", "a \\ b", "a b",
            "not ready", "3‰ of all", "3 of all")
        val keys = answers.map(AnswerKey::of)
        assertEquals(keys.size, keys.toSet().size)
    }

    @Test fun `style does not split an answer`() {
        assertEquals(AnswerKey.of("well-known (fact)"), AnswerKey.of("Well known fact!"))
        assertEquals(AnswerKey.of("خلال ٣ أيام"), AnswerKey.of("خلال 3 أيام"))
        assertEquals(AnswerKey.of("8 − 4"), AnswerKey.of("8 - 4"))
    }

    @Test fun `ordinary punctuation is no difference`() {
        val same = listOf("yes, it is ready", "Yes: it is ready!", "\"yes\" it is ready...", "«Yes» it is ready?")
        assertEquals(1, same.map(AnswerKey::of).toSet().size)
        assertEquals(AnswerKey.of("نعم، جاهز"), AnswerKey.of("نعم جاهز."))
    }
}
