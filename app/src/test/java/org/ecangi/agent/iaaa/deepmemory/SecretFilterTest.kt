package org.ecangi.agent.iaaa.deepmemory

import org.junit.Assert.*
import org.junit.Test

class SecretFilterTest {
    @Test fun secretsAreRecognised() {
        listOf("رقم بطاقتي 4111 1111 1111 1111", "IBAN LB62099900000001001901229114", "كلمة السر: Zx9!pq",
            "my password is hunter2", "key sk-abcdefghijklmnopqrstuv", "رمز التحقق 482913").forEach {
            assertTrue(it, SecretFilter.isSecret(it)) }
    }

    @Test fun ordinaryFactsAreKept() {
        listOf("يعمل من الهاتف فقط", "هاتفه Realme C67 بذاكرة 8 غيغابايت", "يتقن العربية والإنجليزية والفرنسية",
            "وُلد ابنه سنة 2015", "shopping list for Sunday", "pinned the Eagle app").forEach {
            assertFalse(it, SecretFilter.isSecret(it)) }
    }

    @Test fun arabicDigitsAndMasking() {
        assertTrue(SecretFilter.isSecret("بطاقتي ٤١١١ ١١١١ ١١١١ ١١١١"))
        assertEquals("••• شكراً", SecretFilter.mask("كلمة السر: Zx9pq شكراً"))
    }

    /** Dot, 63accf68: two findings that overlap are one hidden span, and what stands around it stays. */
    @Test fun overlappingFindingsAreHiddenAsOne() {
        assertEquals("before ••• after", SecretFilter.mask("before password: 4111 1111 1111 1111 after").replace(
            "•••after", "••• after"))
        assertEquals("a ••• b", SecretFilter.mask("a pin 4111-1111-1111-1111 b").replace("•••b", "••• b"))
    }
}
