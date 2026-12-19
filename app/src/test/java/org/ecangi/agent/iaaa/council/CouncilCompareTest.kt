package org.ecangi.agent.iaaa.council

import org.junit.Assert.*
import org.junit.Test

class CouncilCompareTest {
    private fun a(name: String, text: String) = CouncilAnswer(name, text, null)
    private fun failed(name: String) = CouncilAnswer(name, null, "NETWORK")

    @Test fun numbersAreUnifiedAcrossDigitsAndSeparators() {
        assertEquals(listOf("1234", "3.5", "12"), CouncilCompare.numbers("1,234 and 3,5 and ١٢"))
        assertEquals(listOf("3.5"), CouncilCompare.numbers("3.5 or ٣٫٥"))
    }

    @Test fun differingNumbersAreNamedPerMember() {
        val r = CouncilCompare.compare(listOf(a("A", "The distance is 384400 km"), a("B", "The distance is 400000 km")))
        assertEquals(CouncilCompare.Verdict.NUMBERS_DIFFER, r.verdict)
        assertEquals(listOf("384400"), r.onlyIn["A"]); assertEquals(listOf("400000"), r.onlyIn["B"])
    }

    @Test fun sameNumbersMeansOnlyThatNothingMeasurableDiffers() {
        val r = CouncilCompare.compare(listOf(a("A", "Paris has 2 million people"), a("B", "About 2 million live in Paris")))
        assertEquals(CouncilCompare.Verdict.NO_DIFFERENCE_FOUND, r.verdict); assertTrue(r.sharedWordsPercent > 0)
    }

    @Test fun oneOrNoAnswerIsSaidPlainly() {
        assertEquals(CouncilCompare.Verdict.SINGLE_ANSWER, CouncilCompare.compare(listOf(a("A", "x 1"), failed("B"))).verdict)
        assertEquals(CouncilCompare.Verdict.NO_ANSWER, CouncilCompare.compare(listOf(failed("A"), failed("B"))).verdict)
        assertEquals(CouncilCompare.Verdict.NO_ANSWER, CouncilCompare.compare(emptyList()).verdict)
    }

    @Test fun anAnswerWithoutNumbersAgainstOneWithNumbersIsADifference() {
        val r = CouncilCompare.compare(listOf(a("A", "It is 5"), a("B", "It is unknown")))
        assertEquals(CouncilCompare.Verdict.NUMBERS_DIFFER, r.verdict); assertEquals(listOf("5"), r.onlyIn["A"])
    }
}
