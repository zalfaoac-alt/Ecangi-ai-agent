package org.ecangi.agent.iaaa.deepmemory

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ArchiveIndexTest {
    @Test fun aQuestionBecomesQuotedOrTermsAndNothingElseIsAllowedAsSyntax() {
        val m = ArchiveQuery.match("dentist appointment")
        assertTrue(m != null && m.split(" OR ").all { it.startsWith("\"") && it.endsWith("\"") })
        assertEquals(ArchiveQuery.words("dentist appointment").size, m!!.split(" OR ").size)
    }

    @Test fun aQuestionWithNoWordsGivesNoQuery() {
        assertNull(ArchiveQuery.match(""))
    }

    @Test fun wordsAreDistinctAndCapped() {
        val many = (1..40).joinToString(" ") { "word$it" }
        assertTrue(ArchiveQuery.match(many)!!.split(" OR ").size <= 16)
        assertEquals(ArchiveQuery.words("alpha alpha").size, 1)
    }
}
