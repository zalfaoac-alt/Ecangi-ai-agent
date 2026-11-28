package org.ecangi.agent.iaaa.archive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FtsQueryTest {
    private val safe = Regex("^(\"[\\p{L}\\p{Nd}]+\"( \"[\\p{L}\\p{Nd}]+\")*)?$")

    @Test fun hyphenIsASeparatorNotASyntaxError() {
        assertEquals("\"zx\" \"needle\"", FtsQuery.build("zx-needle"))
    }

    @Test fun operatorsQuotesAndSymbolsCannotChangeTheQuery() {
        val nasty = "NEAR(a b) OR \"x\" * ^ : ( ) NOT - AND"
        val built = FtsQuery.build(nasty)
        assertTrue(built, safe.matches(built))
        assertTrue(built.contains("\"NEAR\""))
    }

    @Test fun arabicLebaneseAndFrenchWordsSurvive() {
        assertEquals("\"شو\" \"اسم\" \"القهوة\"", FtsQuery.build("شو اسم القهوة"))
        assertEquals("\"tzakkar\" \"shou\"", FtsQuery.build("Tzakkar, shou?"))
        assertEquals("\"médecin\" \"s\" \"appelle\"", FtsQuery.build("médecin s'appelle"))
    }

    @Test fun emptyOrSymbolOnlyInputGivesNoQuery() {
        assertEquals("", FtsQuery.build("   "))
        assertEquals("", FtsQuery.build("?!-\"()"))
    }

    @Test fun termCountIsBounded() {
        val many = (1..40).joinToString(" ") { "w$it" }
        assertEquals(16, FtsQuery.build(many).split(" ").size)
    }
}
