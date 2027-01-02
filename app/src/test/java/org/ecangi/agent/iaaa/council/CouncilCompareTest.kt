package org.ecangi.agent.iaaa.council

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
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
        val r = CouncilCompare.compare(listOf(a("A", "Paris has 2 million people"),
            a("B", "About 2 million live in Paris")))
        assertEquals(CouncilCompare.Verdict.NO_DIFFERENCE_FOUND, r.verdict); assertTrue(r.sharedWordsPercent > 0)
    }

    @Test fun oneOrNoAnswerIsSaidPlainly() {
        assertEquals(CouncilCompare.Verdict.SINGLE_ANSWER,
            CouncilCompare.compare(listOf(a("A", "x 1"), failed("B"))).verdict)
        assertEquals(CouncilCompare.Verdict.NO_ANSWER, CouncilCompare.compare(listOf(failed("A"), failed("B"))).verdict)
        assertEquals(CouncilCompare.Verdict.NO_ANSWER, CouncilCompare.compare(emptyList()).verdict)
    }

    @Test fun anAnswerWithoutNumbersAgainstOneWithNumbersIsADifference() {
        val r = CouncilCompare.compare(listOf(a("A", "It is 5"), a("B", "It is unknown")))
        assertEquals(CouncilCompare.Verdict.NUMBERS_DIFFER, r.verdict); assertEquals(listOf("5"), r.onlyIn["A"])
    }

    @Test fun theSameNumberInTwoScriptsIsNotADifference() {
        val r = CouncilCompare.compare(listOf(a("A", "384,400 km"), a("B", "٣٨٤٬٤٠٠ km")))
        assertEquals(CouncilCompare.Verdict.NO_DIFFERENCE_FOUND, r.verdict)
        assertEquals(listOf("384400"), CouncilCompare.numbers("٣٨٤٬٤٠٠"))
    }

    @Test fun aMinusSignIsPartOfTheNumber() {
        assertEquals(CouncilCompare.Verdict.NUMBERS_DIFFER,
            CouncilCompare.compare(listOf(a("A", "It is -5 degrees"), a("B", "It is 5 degrees"))).verdict)
        assertEquals(listOf("2020", "2021"), CouncilCompare.numbers("2020-2021"))
    }

    @Test fun theSameNumbersOnSwappedUnitsAreFlagged() {
        val r = CouncilCompare.compare(listOf(a("A", "2 kg and 5 meters"), a("B", "5 kg and 2 meters")))
        assertEquals(CouncilCompare.Verdict.UNITS_DIFFER, r.verdict)
    }

    @Test fun anAndAfterANumberIsNotAUnitDisagreement() {
        val r = CouncilCompare.compare(listOf(a("A", "It is 5 and more"), a("B", "It is 5.")))
        assertEquals(CouncilCompare.Verdict.NO_DIFFERENCE_FOUND, r.verdict)
    }

    @Test fun anAmbiguousSeparatorIsDisclosedNotGuessed() {
        val r = CouncilCompare.compare(listOf(a("A", "about 1.234 people"), a("B", "about 1,234 people")))
        assertTrue(r.limits.contains("AMBIGUOUS_SEPARATOR"))
        assertTrue(CouncilCompare.compare(listOf(a("A", "it is 3.5"), a("B", "it is 3.5"))).limits.none {
            it == "AMBIGUOUS_SEPARATOR" })
    }

    @Test fun whatTheComparisonCannotDoIsAlwaysSaid() {
        val r = CouncilCompare.compare(listOf(a("A", "five"), a("B", "six")))
        assertTrue(r.limits.contains("WORD_NUMBERS_FRACTIONS_DATES_NOT_COMPARED"))
        val many = (1..60).joinToString(" ")
        assertTrue(CouncilCompare.compare(listOf(a("A", many), a("B", many))).limits.contains("MORE_THAN_40_NUMBERS"))
    }

    @Test fun separatorsAreReadOneWayWhateverTheLayout() {
        assertEquals(listOf("0.125"), CouncilCompare.numbers("0,125"))
        assertEquals(listOf("1234.56"), CouncilCompare.numbers("1,234.56"))
        assertEquals(listOf("1234.56"), CouncilCompare.numbers("1.234,56"))
        assertEquals(listOf("1234567"), CouncilCompare.numbers("1,234,567"))
        assertEquals(listOf("1234567"), CouncilCompare.numbers("1.234.567"))
        assertEquals(listOf("1234"), CouncilCompare.numbers("\u06F1\u06F2\u06F3\u06F4"))
        assertEquals(listOf("3.5"), CouncilCompare.numbers("\u06F3\u066B\u06F5"))
    }

    @Test fun theSameNumberWithAnotherUnitOrCountIsNotTheSame() {
        assertEquals(CouncilCompare.Verdict.UNITS_DIFFER,
            CouncilCompare.compare(listOf(a("A", "2 kg and 2 m"), a("B", "2 kg"))).verdict)
        val gap = CouncilCompare.compare(listOf(a("A", "it is 5 kg"), a("B", "it is 5")))
        assertTrue(gap.limits.contains("NUMBER_WITHOUT_ITS_UNIT_IN_ONE_ANSWER"))
    }

    @Test fun aComparisonOnACutAnswerIsNeverReportedAsNoDifference() {
        val cut = a("A", "It is 5.").copy(truncated = true, fullLength = 9000)
        val r = CouncilCompare.compare(listOf(cut, a("B", "It is 5.")))
        assertEquals(CouncilCompare.Verdict.NO_DIFFERENCE_IN_CUT_ANSWERS, r.verdict)
        assertTrue(r.limits.contains("COMPARED_ON_CUT_ANSWER"))
    }

    @Test fun singleAndEmptyReportsStillCarryTheirLimits() {
        val single = CouncilCompare.compare(listOf(a("A", "one"), failed("B")))
        assertTrue(single.limits.contains("WORD_NUMBERS_FRACTIONS_DATES_NOT_COMPARED"))
        assertTrue(CouncilCompare.compare(emptyList()).limits.isNotEmpty())
    }

    @Test fun cuttingAnAnswerNeverSplitsAnEmoji() {
        val cut = a("A", "ab\uD83D\uDE00cd").cutTo(3)
        assertEquals("ab", cut.text); assertTrue(cut.truncated)
    }
}
