package org.ecangi.agent.iaaa.cite

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class SemanticSupportMoreTest {
    @Before fun fresh() = SemanticSupport.clear()

    @After fun cleanUp() = SemanticSupport.clear()

    @Test fun everyVerdictHasItsReasonCodeAndAnalysisHasNone() {
        assertEquals("semantic_assessment", SemanticSupport.reasonFor(SemanticSupport.Verdict.SUPPORTED))
        assertEquals("partially_supported", SemanticSupport.reasonFor(SemanticSupport.Verdict.PARTIAL))
        assertEquals("contradicted_by_source", SemanticSupport.reasonFor(SemanticSupport.Verdict.CONTRADICTED))
        assertEquals("quote_does_not_support", SemanticSupport.reasonFor(SemanticSupport.Verdict.UNRELATED))
        assertEquals("uncertain_in_source", SemanticSupport.reasonFor(SemanticSupport.Verdict.UNCERTAIN))
        assertEquals("possibly_outdated", SemanticSupport.reasonFor(SemanticSupport.Verdict.OUTDATED))
        assertEquals("uncited_fact", SemanticSupport.reasonFor(SemanticSupport.Verdict.FACT))
        assertNull(SemanticSupport.reasonFor(SemanticSupport.Verdict.ANALYSIS))
    }

    @Test fun contentWordsDropShortWordsNumbersAndMarkers() {
        val words = SemanticSupport.words("The supplier paid [1] twice 12 ab")
        assertEquals(listOf("the", "supplier", "paid", "twice"), words)
        assertEquals(listOf("the", "cat", "sat"), SemanticSupport.words("The CAT sat on it"))
    }

    @Test fun arabicWordsLoseVocalizationAndLetterVariants() {
        assertEquals(listOf("الشركه", "كبيره"), SemanticSupport.words("الشَّرِكَةُ كبيرة"))
    }

    @Test fun aRememberedVerdictIsFoundOnlyInItsOwnScope() {
        SemanticSupport.remember("t1:a", "Claim one here.", listOf("q"), SemanticSupport.Verdict.UNRELATED)
        assertEquals(SemanticSupport.Verdict.UNRELATED, SemanticSupport.verdict("t1:a", "Claim one here.", listOf("q")))
        assertNull(SemanticSupport.verdict("t2:a", "Claim one here.", listOf("q")))
        assertNull(SemanticSupport.verdict("t1:a", "Claim two here.", listOf("q")))
        assertEquals(1, SemanticSupport.liveScopes())
    }

    @Test fun aFinishedTurnDropsItsVerdictsAndRefusesLateOnes() {
        SemanticSupport.remember("turn9:a", "Claim one here.", listOf("q"), SemanticSupport.Verdict.PARTIAL)
        SemanticSupport.remember("other:a", "Claim one here.", listOf("q"), SemanticSupport.Verdict.PARTIAL)
        SemanticSupport.forget("turn9")
        assertNull(SemanticSupport.verdict("turn9:a", "Claim one here.", listOf("q")))
        assertNotNull(SemanticSupport.verdict("other:a", "Claim one here.", listOf("q")))
        SemanticSupport.remember("turn9:a", "Claim one here.", listOf("q"), SemanticSupport.Verdict.SUPPORTED)
        assertNull(SemanticSupport.verdict("turn9:a", "Claim one here.", listOf("q")))
        assertEquals(1, SemanticSupport.liveScopes())
    }

    @Test fun forgettingAnEmptyTurnIdChangesNothing() {
        SemanticSupport.remember("", "Claim one here.", listOf("q"), SemanticSupport.Verdict.FACT)
        SemanticSupport.forget("")
        assertEquals(SemanticSupport.Verdict.FACT, SemanticSupport.verdict("", "Claim one here.", listOf("q")))
    }

    @Test fun onlyTheMostRecentTurnsAreKept() {
        for (i in 1..20) {
            SemanticSupport.remember("turn$i:x", "Claim one here.", listOf("q"), SemanticSupport.Verdict.FACT)
        }
        assertEquals(16, SemanticSupport.liveScopes())
        assertNull(SemanticSupport.verdict("turn1:x", "Claim one here.", listOf("q")))
        assertNotNull(SemanticSupport.verdict("turn20:x", "Claim one here.", listOf("q")))
    }

    @Test fun theKeyIgnoresMarkersButNotQuotesOrTheirOrder() {
        val plain = SemanticSupport.key("Exports fell.", listOf("a", "b"))
        assertEquals(64, plain.length)
        assertEquals(plain, SemanticSupport.key("Exports fell [1].", listOf("a", "b")))
        assertNotEquals(plain, SemanticSupport.key("Exports fell.", listOf("b", "a")))
        assertNotEquals(plain, SemanticSupport.key("Exports fell.", listOf("a")))
    }

    @Test fun literalSupportRejectsQuestionsTooShortClaimsAndUnspacedScripts() {
        val quotes = listOf("Exports fell sharply. Is it over? Yes.")
        assertTrue(SemanticSupport.literallyStated("Exports fell sharply.", quotes))
        assertFalse(SemanticSupport.literallyStated("Is it over?", quotes))
        assertFalse(SemanticSupport.literallyStated("Yes.", quotes))
        assertFalse(SemanticSupport.literallyStated("日本の輸出は減少した。", listOf("日本の輸出は減少した。")))
        assertFalse(SemanticSupport.literallyStated("Exports fell sharply.", emptyList()))
    }

    @Test fun theTurnIdTravelsWithTheCoroutineElement() {
        SemanticSupport.TURN.set("turn-a")
        try {
            assertEquals("turn-a", SemanticSupport.TURN.get())
            assertNotNull(SemanticSupport.turnElement("turn-b"))
        } finally {
            SemanticSupport.TURN.remove()
        }
        assertNull(SemanticSupport.TURN.get())
    }
}
