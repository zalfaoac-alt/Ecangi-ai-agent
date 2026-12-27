package org.ecangi.agent.iaaa.cite

import org.ecangi.agent.iaaa.cite.CitedAnswerVerifier.Citation
import org.ecangi.agent.iaaa.cite.CitedAnswerVerifier.Mode
import org.ecangi.agent.iaaa.cite.CitedAnswerVerifier.Status
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CitedAnswerVerifierTest {
    private val sourceA = "11111111-1111-4111-8111-111111111111"
    private val quoteA = "As of 2025, Greater Beirut has a population of 2.4 million."
    private val quoteB = "The metropolitan area covers 200 square kilometres."
    private val sources = mapOf(sourceA to "Intro. $quoteA $quoteB More text.")
    /** Test double: verbatim containment, mirroring SourceSupportChecker's contract. */
    private val check = CitedAnswerVerifier.QuoteCheck { id, quote ->
        val text = sources[id] ?: return@QuoteCheck "unknown_source"
        if (text.contains(quote)) null else "no_matching_quote"
    }

    private fun verify(answer: String, citations: List<Citation>, tools: Boolean = true,
                       mode: Mode = Mode.RESEARCH, receipts: List<ArithmeticReceipts.Receipt> = emptyList()) =
        // C5 Batch 2: these tests check the citation and number layers; the semantic assessment is stated explicitly.
        CitedAnswerVerifier.verify(mode, tools, answer, citations, check.withAssessment(), receipts = receipts)

    private fun receipt(op: String, a: String, b: String, r: String) =
        ArithmeticReceipts.Receipt(op, java.math.BigDecimal(a), java.math.BigDecimal(b), java.math.BigDecimal(r))

    @Test fun translatedSentenceWithMatchingNumbersIsSupported() {
        val r = verify("يبلغ عدد سكان بيروت الكبرى 2.4 مليون عام 2025 [1].",
            listOf(Citation(1, sourceA, quoteA)))
        assertEquals(Status.SUPPORTED, r.segments.single().status)
        assertEquals(1, r.supportedCount)
    }

    @Test fun numberAbsentFromQuoteIsUnverified() {
        val r = verify("Greater Beirut has 3.5 million people [1].", listOf(Citation(1, sourceA, quoteA)))
        assertEquals(Status.UNVERIFIED, r.segments.single().status)
        assertEquals("number_not_in_quote", r.segments.single().reason)
    }

    @Test fun fabricatedQuoteMakesItsSentenceUnverifiedOnly() {
        val r = verify("Beirut is large [1]. It is old [2].",
            listOf(Citation(1, sourceA, quoteA), Citation(2, sourceA, "Beirut was founded five thousand years ago.")))
        assertEquals(listOf(Status.SUPPORTED, Status.UNVERIFIED), r.segments.map { it.status })
        assertEquals("no_matching_quote", r.segments[1].reason)
    }

    @Test fun sourceFromAnotherRequestIsRejected() {
        val r = verify("Beirut is large [1].", listOf(Citation(1, "22222222-2222-4222-8222-222222222222", quoteA)))
        assertEquals("unknown_source", r.segments.single().reason)
    }

    @Test fun markerWithoutCitationIsUnverified() {
        assertEquals("unknown_citation", verify("Beirut is large [3].", emptyList()).segments.single().reason)
    }

    @Test fun duplicateCitationNumberRetainsValidQuotes() {
        val r = verify("Beirut is large [1].", listOf(Citation(1, sourceA, quoteA), Citation(1, sourceA, quoteA)))
        assertEquals(Status.SUPPORTED, r.segments.single().status)
        assertEquals("$quoteA … $quoteA", r.validCitations.getValue(1).quote)
        assertTrue(r.citationFailures.isEmpty())
    }

    @Test fun missingQuoteOrSourceIsReported() {
        assertEquals("missing_quote", verify("A [1].", listOf(Citation(1, sourceA, null))).segments.single().reason)
        assertEquals("missing_source_id", verify("A [1].", listOf(Citation(1, " ", quoteA))).segments.single().reason)
    }

    @Test fun uncitedNumberInResearchIsUnverifiedButConnectiveProseIsPlain() {
        val r = verify("Here is what I found. The city has 9 districts.", emptyList())
        assertEquals(listOf(Status.PLAIN, Status.UNVERIFIED), r.segments.map { it.status })
        assertEquals("uncited_number", r.segments[1].reason)
    }

    private val resolving = object : CitedAnswerVerifier.QuoteCheck {
        override fun reasonOrNull(sourceId: String, quote: String) = check.reasonOrNull(sourceId, quote)
        override fun sourceFor(quote: String) = sources.keys.firstOrNull { sources.getValue(it).contains(quote) }
    }

    @Test fun missingSourceIdIsResolvedFromTheVerbatimQuote() {
        val r = CitedAnswerVerifier.verify(Mode.RESEARCH, true, "Greater Beirut has 2.4 million people [1].",
            listOf(Citation(1, null, quoteA)), resolving.withAssessment())
        assertEquals(Status.SUPPORTED, r.segments.single().status)
        assertEquals(sourceA, r.validCitations.getValue(1).sourceId)
        assertTrue(r.rejected.isEmpty())
    }

    @Test fun wrongSourceIdIsResolvedButAnInventedQuoteIsStillRejected() {
        val r = CitedAnswerVerifier.verify(Mode.RESEARCH, true, "Beirut has 2.4 million [1]. It is old [2].",
            // B3: a paraphrase needs the assessment
            listOf(Citation(1, "not-a-page", quoteA), Citation(2, null, "Beirut was founded long ago by sailors.")),
                resolving.withAssessment())
        assertEquals(listOf(Status.SUPPORTED, Status.UNVERIFIED), r.segments.map { it.status })
        assertEquals(sourceA, r.validCitations.getValue(1).sourceId)
        assertEquals("missing_source_id", r.citationFailures.getValue(2))
        assertEquals(Citation(2, null, "Beirut was founded long ago by sailors."), r.rejected.getValue(2))
    }

    @Test fun summaryOfCitedFiguresIsDerivedNotUnverified() {
        val r = verify("Greater Beirut has 2.4 million people [1]. So in 2025 it held 2.4 million.",
            listOf(Citation(1, sourceA, quoteA)))
        assertEquals(listOf(Status.SUPPORTED, Status.DERIVED), r.segments.map { it.status })
        assertEquals(2, r.factualCount)
        assertEquals(1, r.supportedCount)
    }

    @Test fun summaryWithANewNumberStaysUnverified() {
        val r = verify("Greater Beirut has 2.4 million people [1]. So it doubled to 4.8 million.",
            listOf(Citation(1, sourceA, quoteA)))
        assertEquals(Status.UNVERIFIED, r.segments[1].status)
        assertEquals("uncited_number", r.segments[1].reason)
    }

    @Test fun tableRowsAreCheckedLikeSentences() {
        val r = verify("| City | People |\n|---|---|\n| Beirut | 2.4 million [1] |\n| Tripoli | 0.7 million |",
            listOf(Citation(1, sourceA, quoteA)))
        assertEquals(listOf(Status.PLAIN, Status.SUPPORTED, Status.UNVERIFIED), r.segments.map { it.status })
    }

    // C5 final closure (GPT B): the former 1-12 exemption accepted "two" in words as the operand 2; removed. A computed
    // result now counts only when both operands are figures of the cited quote, so this sentence is not supported.
    @Test fun arithmeticResultNeedsBothOperandsInTheEvidence() {
        val r = verify("That is 4.8 million for two such cities [1].", listOf(Citation(1, sourceA, quoteA)),
            receipts = listOf(receipt("multiply", "2.4", "2", "4.8")))
        assertEquals(Status.UNVERIFIED, r.segments.single().status)
    }

    // C5 Batch 3 (GPT B): an arithmetic result does not establish a statement about the world.
    @Test fun aComputedResultIsBoundToItsOperandsAndNeverMakesAWorldFact() {
        val calc = listOf(receipt("add", "250", "250", "500"))
        val world = verify("The port handled 500 containers.", listOf(Citation(1, sourceA, quoteA)), receipts = calc)
        assertEquals(Status.UNVERIFIED, world.segments.single().status)
        val cited = verify("The port handled 500 containers [1].", listOf(Citation(1, sourceA, quoteA)),
            receipts = calc)
        assertEquals("operands not in the quote", Status.UNVERIFIED, cited.segments.single().status)
        val shown = verify("250 + 250 = 500.", listOf(Citation(1, sourceA, quoteA)), receipts = calc)
        assertEquals("a shown calculation is derived", Status.DERIVED, shown.segments.single().status)
        assertEquals("calculation", shown.segments.single().reason)
        val noReceipt = CitedAnswerVerifier.verify(Mode.RESEARCH, true, "The port handled 500 containers.",
            listOf(Citation(1, sourceA, quoteA)), check.withAssessment(), setOf("500"))   // computedNumbers alone
        assertEquals("a result without a receipt binds nothing", Status.UNVERIFIED, noReceipt.segments.single().status)
    }

    @Test fun chatWithoutToolsIsPlainEvenWithNumbers() {
        val r = verify("I can help with 3 kinds of tasks.", emptyList(), tools = false, mode = Mode.CHAT)
        assertEquals(Mode.CHAT, r.mode)
        assertEquals(Status.PLAIN, r.segments.single().status)
    }

    @Test fun chatDeclaredButToolsUsedIsTreatedAsResearch() {
        val r = verify("The city has 9 districts.", emptyList(), tools = true, mode = Mode.CHAT)
        assertEquals(Mode.RESEARCH, r.mode)
        assertEquals(Status.UNVERIFIED, r.segments.single().status)
    }

    @Test fun listNumberingIsNotTreatedAsAFact() {
        val r = verify("1. Beirut is the capital [1].", listOf(Citation(1, sourceA, quoteA)))
        assertEquals(Status.SUPPORTED, r.segments.single().status)
        assertNull(r.segments.single().reason)
    }

    @Test fun plainTextKeepsParagraphsAndListLines() {
        val r = verify("Hello! I can help.\n\n- Search the web [1].\n- Read pages.",
            listOf(Citation(1, sourceA, quoteA)))
        assertEquals("Hello! I can help.\n\n- Search the web.\n- Read pages.", r.plainText)
    }

    @Test fun plainTextRemovesMarkers() {
        val r = verify("Beirut is large [1]. Yes.", listOf(Citation(1, sourceA, quoteA)))
        assertEquals("Beirut is large. Yes.", r.plainText)
    }

    @Test fun repeatedNumberSupportsDifferentFigures() {
        val r = verify("Beirut has 2.4 million people [1]. Its area is 200 square kilometres [1].",
            listOf(Citation(1, sourceA, quoteA), Citation(1, sourceA, quoteB)))
        assertEquals(listOf(Status.SUPPORTED, Status.SUPPORTED), r.segments.map { it.status })
        assertEquals(Citation(1, sourceA, "$quoteA … $quoteB"), r.validCitations.getValue(1))
        assertTrue(r.rejected.isEmpty())
    }

    @Test fun repeatedNumberIgnoresInventedQuote() {
        val r = verify("Beirut has 2.4 million people [1]. Its area is 900 square kilometres [1].",
            listOf(Citation(1, sourceA, "The area is 900 square kilometres."), Citation(1, sourceA, quoteA)))
        assertEquals(listOf(Status.SUPPORTED, Status.UNVERIFIED), r.segments.map { it.status })
        assertEquals("number_not_in_quote", r.segments[1].reason)
        assertEquals(quoteA, r.validCitations.getValue(1).quote)
        assertTrue(r.citationFailures.isEmpty())
        assertTrue(r.rejected.isEmpty())
    }

    @Test fun repeatedNumberWithNoValidQuoteKeepsFirstFailure() {
        val first = Citation(1, sourceA, "The area is 900 square kilometres.")
        val r = verify("The area is 900 square kilometres [1].",
            listOf(first, Citation(1, null, "The population is 8 million.")))
        assertEquals(Status.UNVERIFIED, r.segments.single().status)
        assertEquals("no_matching_quote", r.citationFailures.getValue(1))
        assertEquals(first, r.rejected.getValue(1))
        assertTrue(r.validCitations.isEmpty())
    }

    @Test fun roundedFigureWithScaleWordIsSupported() {
        val accepting = CitedAnswerVerifier.QuoteCheck { _, _ -> null }
        val r = CitedAnswerVerifier.verify(CitedAnswerVerifier.Mode.RESEARCH, true,
            "Lebanon has about 5.9 million people [1].",
            listOf(Citation(1, sourceA, "Lebanon 2026 population is estimated at 5,897,467 people.")),
            accepting.withAssessment())
        assertEquals(Status.SUPPORTED, r.segments.single().status)
    }

    @Test fun yearOrLongFigureFromTheCitedPageIsSupportedButSmallCountIsNot() {
        val pageCheck = object : CitedAnswerVerifier.QuoteCheck {
            override fun reasonOrNull(sourceId: String, quote: String) = check.reasonOrNull(sourceId, quote)
            override fun pageNumbers(sourceId: String) = setOf("2019", "433249", "7")
        }
        val ok = CitedAnswerVerifier.verify(CitedAnswerVerifier.Mode.RESEARCH, true,
            "In 2019 Beirut had 433,249 residents and 2.4 million in the metro area [1].",
            listOf(Citation(1, sourceA, quoteA)), pageCheck.withAssessment())
        // C5 Batch 2 (AUD-02): a long figure found elsewhere on the page, not in the quote, is no longer direct
        // support.
        // Batch 3 (GPT): it was DERIVED on number membership alone, a bypass; it is now not established.
        assertEquals(Status.UNVERIFIED, ok.segments.single().status)
        assertEquals("figure_outside_quote", ok.segments.single().reason)
        val small = CitedAnswerVerifier.verify(CitedAnswerVerifier.Mode.RESEARCH, true,
            "Greater Beirut has 2.4 million people in 7 districts [1].",
            listOf(Citation(1, sourceA, quoteA)), pageCheck)
        assertEquals(Status.UNVERIFIED, small.segments.single().status)
    }

    @Test fun dateDayFromTheCitedPageIsSupported() {
        val pageCheck = object : CitedAnswerVerifier.QuoteCheck {
            override fun reasonOrNull(sourceId: String, quote: String) = check.reasonOrNull(sourceId, quote)
            override fun pageNumbers(sourceId: String) = setOf("16", "2026")
        }
        val r = CitedAnswerVerifier.verify(CitedAnswerVerifier.Mode.RESEARCH, true,
            "On 16 September 2026 Greater Beirut had 2.4 million people [1]. The figure dates from 2026.",
            listOf(Citation(1, sourceA, quoteA)), pageCheck.withAssessment())
        assertEquals(listOf(Status.SUPPORTED, Status.DERIVED), r.segments.map { it.status })
    }

    @Test fun swappedCitationNumbersAreDerivedNotSupported() {
        val r = verify("Beirut has 2.4 million people [2]. Its area is 200 square kilometres [1].",
            listOf(Citation(1, sourceA, quoteA), Citation(2, sourceA, quoteB)))
        assertEquals(listOf(Status.DERIVED, Status.DERIVED), r.segments.map { it.status })
        assertEquals("number_in_other_citation", r.segments[0].reason)
    }

    @Test fun strippingAMarkerDoesNotLeaveADanglingPreposition() {
        assertEquals("علاوة 53.8% (محسوبة من الأرقام نفسها).",
            CitedAnswerVerifier.stripMarkers("علاوة 53.8% (محسوبة من الأرقام نفسها في [4])."))
        assertEquals("Premium of 54% as reported.", CitedAnswerVerifier.stripMarkers("Premium of 54% as reported [2]."))
        assertEquals("Le chiffre est stable.", CitedAnswerVerifier.stripMarkers("Le chiffre est stable ([3])."))
    }

    @Test fun ordinaryWordsAtTheEndOfASentenceAreKept() {
        assertEquals("Sign in.", CitedAnswerVerifier.stripMarkers("Sign in."))
        assertEquals("لا أعرف من.", CitedAnswerVerifier.stripMarkers("لا أعرف من."))
        assertEquals("call f() now", CitedAnswerVerifier.stripMarkers("call f() now"))
    }
    @Test fun verbatimQuoteWithOppositePolarityDoesNotSupportTheClaim() {
        val cases = listOf(
            "The coastal trail is open" to "The coastal trail is not open.",
            "The coastal trail isn't open" to "The coastal trail is open.",
            "Le sentier est ouvert" to "Le sentier n’est pas ouvert.",
            "المدخل الشرقي يدعم الكراسي المتحركة" to "المدخل الشرقي لا يدعم الكراسي المتحركة."
        )
        for ((claim, quote) in cases) {
            val check = CitedAnswerVerifier.QuoteCheck { id, q ->
                if (id == sourceA && q == quote) null else "no_matching_quote"
            }
            val result = CitedAnswerVerifier.verify(Mode.RESEARCH, true, "$claim [1].",
                listOf(Citation(1, sourceA, quote)), check)
            assertEquals(claim, Status.UNVERIFIED, result.segments.single().status)
            assertEquals("quote_polarity_conflict", result.segments.single().reason)
        }
    }

    @Test fun matchingNumbersDoNotOverrideAnExplicitlyOppositeQuote() {
        val quote = "The station does not serve 9 routes."
        val source = CitedAnswerVerifier.QuoteCheck { _, q -> if (q == quote) null else "no_matching_quote" }
        val result = CitedAnswerVerifier.verify(Mode.RESEARCH, true, "The station does serve 9 routes [1].",
            listOf(Citation(1, sourceA, quote)), source)
        assertEquals("quote_polarity_conflict", result.segments.single().reason)
    }
}
