package org.ecangi.agent.iaaa.cite

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** C5 Batch 2, AUD-01 (helper level): deterministic positive support is strict; anything it cannot show goes to
 * assessment. */
class SemanticSupportTest {
    private fun stated(claim: String, vararg quotes: String) = SemanticSupport.literallyStated(claim, quotes.toList())

    // C5 Batch 3 (GPT A): the fast path is word-for-word only (or before a trailing attribution); the former
    // stemming / added-words positives now go to the assessment, which may still accept them as paraphrase.
    @Test fun onlyTheSameWordsAreStated() {
        assertTrue(stated("The shipment arrived at Beirut port [1].", "The shipment arrived at Beirut port."))
        // C5 final closure (GPT A): attribution is kept (it changes who asserts it), so these go to the assessment.
        assertFalse("trailing attribution", stated("Exports fell 5% in 2024.",
            "Exports fell 5% in 2024, customs data show."))
        assertFalse("French attribution", stated("Les exportations ont baissé en 2024.",
            "Les exportations ont baissé en 2024, selon les douanes."))
        assertTrue("canonical Unicode (NFC)", stated("Le café a ouvert en 2024.", "Le cafe\u0301 a ouvert en 2024."))
        assertFalse("a question is not an assertion", stated("The port is closed today.", "The port is closed today?"))
        assertFalse("vocalization is meaning", stated("عَلِمَ الطالب الدرس.", "عُلِّمَ الطالب الدرس."))
        assertFalse("case is kept", stated("the Port Is Closed.", "The port is closed."))
        assertTrue("Arabic, same words", stated("ارتفعت الصادرات هذا العام.", "ارتفعت الصادرات هذا العام."))
        assertFalse("quote adds words", stated("The shipment arrived at Beirut port.",
            "The shipment arrived at Beirut port on schedule."))
        assertFalse("stemmed paraphrase", stated("The ministry approved the inspection.",
            "The ministry has approved inspections of all ports."))
        assertFalse("a fact after the comma is not attribution", stated("Exports fell.", "Exports fell, imports rose."))
    }

    @Test fun aChangedPredicateOrAnAddedFactIsNotStated() {
        assertFalse("changed predicate", stated("The shipment was inspected at Beirut port [1].",
            "The shipment arrived at Beirut port on schedule."))
        assertFalse("compound, second half missing", stated("The port reopened and the customs office was closed.",
            "The port reopened on Monday."))
        assertFalse("authentic but irrelevant", stated("The central bank raised interest rates.",
            "The football season opened in August."))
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

    @Test fun reversedRolesPermissionAndNearMissNamesAreNeverStated() {
        assertFalse("GPT case: supplier/customer reversed",
            stated("The customer paid the supplier for returned goods.",
            "The supplier paid the customer for returned goods."))
        assertFalse("GPT case: permission turned into obligation",
            stated("The driver shall enter the warehouse.", "The driver can enter the warehouse."))
        assertFalse("GPT case: contractor confused with contract",
            stated("The contract requires inspection.", "The contractor requires inspection."))
        assertTrue("true literal positive kept", stated("The driver can enter the warehouse.",
            "The driver can enter the warehouse."))
    }

    // C5 Batch 3 (GPT A, second audit): five more meaning changes the earlier subsequence rule accepted.
    @Test fun voiceConnectiveQuantifierConditionAndTenseAreNeverStated() {
        assertFalse("passive reverses the payer", stated("The customer paid the supplier.",
            "The customer was paid by the supplier."))
        assertFalse("or is not and", stated("The truck carries apples and oranges.",
            "The truck carries apples or oranges."))
        assertFalse("some drivers are not drivers", stated("Drivers can enter the warehouse.",
            "Some drivers can enter the warehouse."))
        assertFalse("a condition is not dropped", stated("The driver can enter the warehouse.",
            "The driver can enter the warehouse after inspection."))
        assertFalse("past is not present", stated("The port is closed.", "The port was closed."))
    }

    @Test fun verdictsAreKeptPerSentenceQuotesAndScope() {
        SemanticSupport.clear()
        assertNull(SemanticSupport.verdict("s1", "A b c.", listOf("q")))
        SemanticSupport.remember("s1", "A b c [1].", listOf("q"), SemanticSupport.Verdict.PARTIAL)
        assertEquals("markers do not change the sentence", SemanticSupport.Verdict.PARTIAL,
            SemanticSupport.verdict("s1", "A b c.", listOf("q")))
        assertNull("other quotes, other assessment", SemanticSupport.verdict("s1", "A b c.", listOf("r")))
        assertNull("another turn never reuses it", SemanticSupport.verdict("s2", "A b c.", listOf("q")))
        SemanticSupport.clear()
    }

    @Test fun correlationIsNotLiteralCausalEvidence() {
        org.junit.Assert.assertFalse(SemanticSupport.literallyStated(
            "The intervention caused improvement.", listOf("The intervention was associated with improvement.")))
    }

    @Test fun quoteBoundariesCannotAliasDifferentEvidence() {
        val claim = "The intervention caused improvement."
        val one = listOf("Association only.\u0000No causal result.")
        val two = listOf("Association only.", "No causal result.")
        org.junit.Assert.assertNotEquals(SemanticSupport.key(claim, one), SemanticSupport.key(claim, two))
    }

}
