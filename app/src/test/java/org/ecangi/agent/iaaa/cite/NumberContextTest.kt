package org.ecangi.agent.iaaa.cite

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** C5 Batch 2, AUD-02 (helper level): the same number with another magnitude, period, year or entity is not support. */
class NumberContextTest {
    private fun mismatch(claim: String, quote: String) =
        NumberContext.mismatch(claim.lowercase(), listOf(quote.lowercase()))
    private fun association(claim: String, quote: String) = NumberContext.association(claim, listOf(quote))

    @Test fun magnitude() {
        assertEquals("magnitude_mismatch", mismatch("Revenue was 5 billion dollars.",
            "Revenue was 5 million dollars in 2024."))
        assertEquals("magnitude_mismatch", mismatch("بلغت الإيرادات 5 مليارات دولار.",
            "Les revenus ont atteint 5 millions de dollars."))
        assertNull(mismatch("Revenue was 5 billion dollars.", "Revenue was 5 billion dollars in 2024."))
        assertNull("the same amount written differently",
            mismatch("Revenue was 5 billion dollars.", "Revenue was 5,000 million or 5 billion dollars."))
    }

    @Test fun period() {
        assertEquals("period_mismatch", mismatch("The wage is 600 dollars per year.",
            "The wage is 600 dollars per month."))
        assertEquals("period_mismatch", mismatch("Le salaire est de 600 dollars par an.", "الأجر 600 دولار شهريا."))
        assertNull(mismatch("The wage is 600 dollars a month.", "The wage is 600 dollars per month."))
        assertNull("no period in the quote: no veto",
            mismatch("The wage is 600 dollars per month.", "The wage is 600 dollars."))
    }

    @Test fun unitsStillApply() {
        assertEquals("unit_mismatch", mismatch("The deficit was 3.5 billion dollars.",
            "The deficit was 3.5 billion euros."))
    }

    @Test fun qualifiedLebanesePoundsAreNotBritishPounds() {
        assertNull(mismatch("سعر الصرف 89,500 ليرة لبنانية.", "One US dollar buys 89,500 Lebanese pounds."))
        assertNull(mismatch("سعر الصرف 89,500 ليرة لبنانية.", "Le dollar vaut 89 500 livres libanaises."))
        assertEquals("unit_mismatch", mismatch("سعر الصرف 89,500 ليرة لبنانية.", "The price is 89,500 British pounds."))
        assertEquals("unit_mismatch", mismatch("The price is 89,500 GBP.", "The price is 89,500 Lebanese pounds."))
        assertEquals("unit_mismatch", mismatch("The price is 89,500 USD.", "The price is 89,500 Lebanese pounds."))
    }

    @Test fun dateAssociation() {
        val quote = "Revenue was 120 million in 2023 and 150 million in 2024, the report shows."
        assertEquals("date_association_mismatch", association("Revenue was 150 million in 2023.", quote))
        assertNull(association("Revenue was 150 million in 2024.", quote))
        assertNull("a single dated figure has nothing to confuse",
            association("Revenue was 150 million in 2024.", "Revenue was 150 million in 2024."))
    }

    @Test fun entityAssociation() {
        val quote = "Apple reported 10 billion in profit while Microsoft reported 20 billion."
        assertEquals("entity_association_mismatch", association("Microsoft reported 10 billion in profit.", quote))
        assertNull(association("Apple reported 10 billion in profit.", quote))
    }
}
