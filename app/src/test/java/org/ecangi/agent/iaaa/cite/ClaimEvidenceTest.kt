package org.ecangi.agent.iaaa.cite

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** C5.4 (helper level): each narrow veto, in several languages, and the legitimate cases it must leave alone. */
class ClaimEvidenceTest {
    private fun veto(claim: String, quote: String, page: String = quote) =
        ClaimEvidence.veto(claim, listOf(quote), listOf(page), 2026)

    @Test fun legitimateSupportIsLeftAlone() {
        assertNull(veto("Inflation reached 15.2 percent in March 2025.",
            "Inflation reached 15.2 percent in March 2025, the bank said."))
        assertNull("hedge kept", veto("The airport may open in 2027.",
            "The new airport could open in 2027, the ministry said."))
        assertNull("estimate kept", veto("About 5 million people live there.",
            "About 5 million people live in the region."))
        assertNull("Arabic hedge kept", veto("قد يفتتح المطار عام 2027.",
            "The new airport could open in 2027, the ministry said."))
        assertNull("May is a month", veto("The law took effect on 5 May 2024.",
            "The law took effect on 5 May 2024 after publication."))
        assertNull("both directions said", veto("Exports rose in 2023 and fell in 2024.",
            "Exports fell in 2024 after rising the year before."))
        assertNull("a change is not a range", veto("The rate rose to 7 percent.",
            "The rate rose from 5 percent to 7 percent."))
    }

    @Test fun uncertaintyAllegationAndConditionAreKept() {
        assertEquals("uncertain_in_source", veto("The airport will open in 2027.",
            "The new airport could open in 2027, the ministry said."))
        assertEquals("uncertain_in_source", veto("Le projet sera achevé en 2027.",
            "Das Projekt könnte 2027 abgeschlossen werden."))
        assertEquals("allegation_in_source", veto("The mayor received 2 million dollars.",
            "The mayor allegedly received 2 million dollars in bribes."))
        assertEquals("allegation_in_source", veto("تلقى رئيس البلدية مليوني دولار.",
            "Le maire aurait reçu deux millions de dollars."))
        assertEquals("condition_in_source", veto("The tax will rise to 11 percent.",
            "The tax will rise to 11 percent if parliament approves the budget."))
    }

    @Test fun estimatesAndRangesAreKept() {
        assertEquals("estimate_in_source", veto("5 million people live there.",
            "An estimated 5 million people live in the region."))
        assertEquals("estimate_in_source", veto("يعيش هناك 5 ملايين شخص.",
            "Environ 5 millions de personnes vivent dans la région."))
        assertEquals("range_in_source", veto("The project costs 5 billion dollars.",
            "The project will cost 5-7 billion dollars in total."))
    }

    @Test fun oppositeDirectionsInAnyLanguageContradict() {
        assertEquals("contradicted_by_source", veto("Exports rose 5% in 2024.",
            "Exports fell 5% in 2024, customs data show."))
        assertEquals("contradicted_by_source", veto("Exports rose 5% in 2024.",
            "Les exportations ont baissé de 5 % en 2024."))
        assertEquals("contradicted_by_source", veto("ارتفعت الصادرات 5% في 2024.",
            "Exports declined 5% in 2024, customs data show."))
        assertEquals("contradicted_by_source", veto("Exports increased 5% in 2024.", "根据海关总署的数据，中国出口在2024年下降了5%。"))
        assertEquals("contradicted_by_source", veto("Parliament approved the bill in 2024.",
            "Parliament rejected the bill in a vote in 2024."))
    }

    @Test fun aNegationAcrossScriptsContradicts() {
        assertEquals("translation_polarity_conflict",
            veto("رفعت الحكومة أسعار الوقود في 2024.", "The government did not raise fuel prices in 2024."))
        assertEquals("translation_polarity_conflict",
            veto("The government raised fuel prices in 2024.",
            "Правительство не повышало цены на топливо в 2024 году."))
    }

    @Test fun unitsCurrenciesAndPercentKindsMustAgree() {
        assertEquals("unit_mismatch", veto("The deficit was 3.5 billion dollars in 2024.",
            "The budget deficit was 3.5 billion euros in 2024."))
        assertEquals("unit_mismatch", veto("Unemployment fell by 2 percent in 2024.",
            "Unemployment fell by 2 percentage points in 2024."))
        assertNull(veto("The deficit was 3.5 billion euros in 2024.", "The budget deficit was €3.5 billion in 2024."))
        assertNull("a unit the quote does not write is not a mismatch",
            veto("The deficit was 3.5 billion euros.", "The deficit was 3.5 billion in 2024."))
    }

    @Test fun anOldSourceDoesNotProveTheCurrentState() {
        assertEquals("possibly_outdated", veto("The minimum wage is currently 675,000 pounds.",
            "In 2019 the minimum wage was 675,000 pounds per month."))
        assertNull(veto("In 2019 the minimum wage was 675,000 pounds.",
            "In 2019 the minimum wage was 675,000 pounds per month."))
    }

    @Test fun anotherNamedEntityIsNotSupport() {
        val page = "In fiscal 2024, Microsoft reported revenue of 245 billion dollars, the company said."
        assertEquals("entity_not_in_source", veto("In fiscal 2024, Apple reported revenue of 245 billion dollars.",
            page, page))
        assertNull(veto("In fiscal 2024, Microsoft reported revenue of 245 billion dollars.", page, page))
    }
}
