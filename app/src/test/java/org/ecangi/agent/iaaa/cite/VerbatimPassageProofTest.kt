package org.ecangi.agent.iaaa.cite

import org.junit.Assert.*
import org.junit.Test

class VerbatimPassageProofTest {
    @Test fun namesUnitsAndQuantitiesAreNeverInterchangeableAcrossFiveForms() {
        val cases = listOf(
            "The city recorded 25 tonnes of sand." to "The city recorded 25 tonnes of gravel.",
            "سُجِّل ٢٥ كيلوغرامًا من الرمل." to "سُجِّل ٢٥ غرامًا من الرمل.",
            "سجّلنا ٢٥ كيلو من الحَبّ." to "سجّلنا ٢٥ كيلو من الرمل.",
            "Sejjallna 25 kilo raml." to "Sejjallna 25 kilo 7asa.",
            "La ville a livré 25 tonnes de sable." to "La ville a livré 25 tonnes de gravier."
        )
        for ((source, changed) in cases) {
            val found = VerbatimPassageProof.blocks("Separate heading\n\n$source\n\nOther section.")
            assertTrue(VerbatimPassageProof.matches(found, source, source))
            assertFalse(VerbatimPassageProof.matches(found, source, changed))
            assertFalse(VerbatimPassageProof.matches(found, changed, changed))
        }
    }

    @Test fun aClippedClaimBelowAnUnverifiedAllegationCannotBorrowTrust() {
        val excerpt = "The council approved the application."
        val contextual = VerbatimPassageProof.blocks("This refuted allegation was circulated:\n$excerpt")
        assertFalse(VerbatimPassageProof.matches(contextual, excerpt, excerpt))
        assertTrue(VerbatimPassageProof.matches(VerbatimPassageProof.blocks("Other paragraph\n\n$excerpt"), excerpt, excerpt))
    }

    @Test fun layoutMayWrapButSignsUnitsAndTranslationsMayNotChange() {
        val source = "La ville couvre 25 m²."
        val blocks = VerbatimPassageProof.blocks("La ville\n   couvre 25 m².")
        assertTrue(VerbatimPassageProof.matches(blocks, source, source))
        assertFalse(VerbatimPassageProof.matches(blocks, source, "La ville couvre 25 m2."))
        assertFalse(VerbatimPassageProof.matches(blocks, source, "The city covers 25 m²."))
        assertFalse(VerbatimPassageProof.matches(blocks, source, "La ville couvre -25 m²."))
    }

    @Test fun onlyTrailingMarkersCanBeTakenOutOfTheClaim() {
        assertEquals("Une assertion.", VerbatimPassageProof.assertion("Une assertion [1]."))
        assertEquals("Une assertion.", VerbatimPassageProof.assertion("Une assertion. [1]"))
        assertEquals("نُشر التقرير.", VerbatimPassageProof.assertion("نُشر التقرير [1] [2]."))
        assertNull(VerbatimPassageProof.assertion("A [1] merged quote [2]."))
        assertNull(VerbatimPassageProof.assertion("No citations."))
    }
}
