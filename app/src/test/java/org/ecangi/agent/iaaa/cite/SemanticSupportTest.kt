package org.ecangi.agent.iaaa.cite

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** C5 Batch 2, AUD-01 (helper level): deterministic positive support is strict; anything it cannot show goes to assessment. */
class SemanticSupportTest {
    private fun stated(claim: String, vararg quotes: String) = SemanticSupport.lexicallyStated(claim, quotes.toList())

    @Test fun aSentenceWhoseWordsAreInTheQuoteIsStated() {
        assertTrue(stated("The shipment arrived at Beirut port [1].", "The shipment arrived at Beirut port on schedule."))
        assertTrue("light stemming", stated("The ministry approved the inspection.", "The ministry has approved inspections of all ports."))
        assertTrue("Arabic article and conjunction", stated("ارتفعت الصادرات.", "وارتفعت صادرات لبنان هذا العام."))
    }

    @Test fun aChangedPredicateOrAnAddedFactIsNotStated() {
        assertFalse("changed predicate", stated("The shipment was inspected at Beirut port [1].", "The shipment arrived at Beirut port on schedule."))
        assertFalse("compound, second half missing", stated("The port reopened and the customs office was closed.", "The port reopened on Monday."))
        assertFalse("authentic but irrelevant", stated("The central bank raised interest rates.", "The football season opened in August."))
    }

    @Test fun anotherEntityAnywhereInTheSentenceIsNotStated() {
        assertFalse("first word", stated("Apple reported record revenue.", "Microsoft reported record revenue."))
        assertFalse("non-Latin name", stated("أعلن سعيد عن الخطة.", "أعلن كريم عن الخطة."))
        assertFalse("agency swap", stated("The IMF published the forecast.", "The World Bank published the forecast."))
    }

    @Test fun translationsAndUnspacedScriptsAreNeverDecidedLexically() {
        assertFalse(stated("Exports fell in 2024.", "Les exportations ont baissé en 2024."))
        assertFalse(stated("出口下降了。", "出口下降了，海关说。"))
    }

    @Test fun verdictsAreKeptPerSentenceAndQuotes() {
        SemanticSupport.clear()
        assertNull(SemanticSupport.verdict("A b c.", listOf("q")))
        SemanticSupport.remember("A b c [1].", listOf("q"), SemanticSupport.Verdict.PARTIAL)
        assertEquals("markers do not change the sentence", SemanticSupport.Verdict.PARTIAL, SemanticSupport.verdict("A b c.", listOf("q")))
        assertNull("other quotes, other assessment", SemanticSupport.verdict("A b c.", listOf("r")))
        SemanticSupport.clear()
    }
}
