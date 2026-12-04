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
                       mode: Mode = Mode.RESEARCH, computed: Set<String> = emptySet()) =
        CitedAnswerVerifier.verify(mode, tools, answer, citations, check, computed)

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
            listOf(Citation(1, null, quoteA)), resolving)
        assertEquals(Status.SUPPORTED, r.segments.single().status)
        assertEquals(sourceA, r.validCitations.getValue(1).sourceId)
        assertTrue(r.rejected.isEmpty())
    }

    @Test fun wrongSourceIdIsResolvedButAnInventedQuoteIsStillRejected() {
        val r = CitedAnswerVerifier.verify(Mode.RESEARCH, true, "Beirut has 2.4 million [1]. It is old [2].",
            listOf(Citation(1, "not-a-page", quoteA), Citation(2, null, "Beirut was founded long ago by sailors.")), resolving)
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

    @Test fun arithmeticResultMayAppearWithoutQuote() {
        val r = verify("That is 4.8 million for two such cities [1].", listOf(Citation(1, sourceA, quoteA)),
            computed = setOf("4.8"))
        assertEquals(Status.SUPPORTED, r.segments.single().status)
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
        val r = verify("Hello! I can help.\n\n- Search the web [1].\n- Read pages.", listOf(Citation(1, sourceA, quoteA)))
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
            listOf(Citation(1, sourceA, "Lebanon 2026 population is estimated at 5,897,467 people.")), accepting)
        assertEquals(Status.SUPPORTED, r.segments.single().status)
    }

    @Test fun yearOrLongFigureFromTheCitedPageIsSupportedButSmallCountIsNot() {
        val pageCheck = object : CitedAnswerVerifier.QuoteCheck {
            override fun reasonOrNull(sourceId: String, quote: String) = check.reasonOrNull(sourceId, quote)
            override fun pageNumbers(sourceId: String) = setOf("2019", "433249", "7")
        }
        val ok = CitedAnswerVerifier.verify(CitedAnswerVerifier.Mode.RESEARCH, true,
            "In 2019 Beirut had 433,249 residents and 2.4 million in the metro area [1].",
            listOf(Citation(1, sourceA, quoteA)), pageCheck)
        assertEquals(Status.SUPPORTED, ok.segments.single().status)
        val small = CitedAnswerVerifier.verify(CitedAnswerVerifier.Mode.RESEARCH, true,
            "Greater Beirut has 2.4 million people in 7 districts [1].",
            listOf(Citation(1, sourceA, quoteA)), pageCheck)
        assertEquals(Status.UNVERIFIED, small.segments.single().status)
    }

    @Test fun aCalendarDateCannotBeAssembledFromPageNumbers() {
        val pageCheck = object : CitedAnswerVerifier.QuoteCheck {
            override fun reasonOrNull(sourceId: String, quote: String) = check.reasonOrNull(sourceId, quote)
            override fun pageNumbers(sourceId: String) = setOf("16", "2026")
        }
        val r = CitedAnswerVerifier.verify(CitedAnswerVerifier.Mode.RESEARCH, true,
            "On 16 September 2026 Greater Beirut had 2.4 million people [1]. The figure dates from 2026.",
            listOf(Citation(1, sourceA, quoteA)), pageCheck)
        assertEquals(listOf(Status.UNVERIFIED, Status.DERIVED), r.segments.map { it.status })
        assertEquals("date_not_in_quote", r.segments.first().reason)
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

    @Test fun T1_orphanCitationIsReplacedInTextAndSegments() {
        val r = verify("Beirut is large [1]. It is old [2].", listOf(Citation(1, sourceA, quoteA)))
        assertEquals("Beirut is large. It is old بدون مصدر.", r.plainText)
        assertEquals(listOf(1), r.segments[0].markers)
        assertEquals(listOf(2), r.segments[1].markers)
        assertEquals("It is old [2].", r.segments[1].text)
        assertEquals("Beirut is large [1]. It is old [2].", r.answer)
        assertEquals("unknown_citation", r.segments[1].reason)
        assertEquals(setOf(1), r.validCitations.keys)
    }

    private fun literalProof(answer: String, vararg quotes: String, computed: Set<String> = emptySet()): List<SegmentResult> {
        val checker = org.ecangi.agent.iaaa.SourceSupportChecker()
        val ids = quotes.indices.map { "source-$it" }
        val localSources = ids.zip(quotes.toList()).toMap()
        val quoteCheck = object : CitedAnswerVerifier.QuoteCheck {
            override fun reasonOrNull(sourceId: String, quote: String) = checker.checkLiteralQuote(sourceId, quote, localSources).reason
            override fun pageNumbers(sourceId: String) = NumberTokens.extract(localSources[sourceId].orEmpty())
        }
        return CitedAnswerVerifier.verify(Mode.RESEARCH, true, answer,
            ids.mapIndexed { index, id -> Citation(index + 1, id, quotes[index]) }, quoteCheck, computed)
            .segments.map { SegmentResult(it.status, it.reason) }
    }

    private data class SegmentResult(val status: Status, val reason: String?)

    @Test fun sameDayAndYearInDifferentMonthsCannotSupportAnExplicitDate() {
        val quote = "The regional timetable starts on 16 October 2026."
        assertEquals(listOf(SegmentResult(Status.UNVERIFIED, "date_mismatch")),
            literalProof("The regional timetable starts on 16 September 2026 [1].", quote))
        assertEquals(listOf(SegmentResult(Status.UNVERIFIED, "date_mismatch")),
            literalProof("The regional timetable starts on 16 October 2025 [1].", quote))
        assertEquals(listOf(SegmentResult(Status.SUPPORTED, null)),
            literalProof("يبدأ الجدول في ١٦ تشرين الأول ٢٠٢٦ [1].", quote))
        assertEquals(listOf(SegmentResult(Status.SUPPORTED, null)),
            literalProof("Le calendrier commence le 2026-10-16 [1].", quote))
    }

    @Test fun namedActorsCannotBorrowARelatedQuantityFromAnotherActor() {
        val quote = "North Depot recorded 16 arrivals; South Depot recorded 42 arrivals today."
        assertEquals(listOf(SegmentResult(Status.UNVERIFIED, "entity_mismatch"), SegmentResult(Status.UNVERIFIED, "entity_mismatch")),
            literalProof("North Depot recorded 42 arrivals [1]. North Depot recorded 42 arrivals today.", quote))
        assertEquals(listOf(SegmentResult(Status.SUPPORTED, null)),
            literalProof("South Depot recorded 42 arrivals [1].", quote))
        assertEquals(listOf(SegmentResult(Status.UNVERIFIED, "entity_not_in_quote")),
            literalProof("North Depot recorded 42 arrivals [1].", "The regional report lists 42 total arrivals."))
    }

    @Test fun aCorrectDateInAnotherActorsFrameCannotSupportTheClaim() {
        val quote = "North Depot opened on 16 October 2026; South Depot opened on 16 September 2026."
        assertEquals(listOf(SegmentResult(Status.UNVERIFIED, "date_attribution_mismatch")),
            literalProof("North Depot opened on 16 September 2026 [1].", quote))
        assertEquals(listOf(SegmentResult(Status.SUPPORTED, null)),
            literalProof("On 16 October 2026, North Depot opened [1].", quote))
    }

    @Test fun calendarDayInAQuoteIsNotAnUnrelatedNumericOperand() {
        assertEquals(listOf(SegmentResult(Status.UNVERIFIED, "number_not_in_quote")),
            literalProof("The report counted 16 active vehicles [1].", "The regional report was published on 16 October 2026."))
    }

    @Test fun sameFigureInDifferentKnownUnitsIsNotVerifiedOrDerived() {
        val proof = "The survey measured the road as 10 kilometres."
        assertEquals(listOf(SegmentResult(Status.UNVERIFIED, "unit_mismatch"), SegmentResult(Status.UNVERIFIED, "unit_mismatch")),
            literalProof("The road measures 10 metres [1]. Its length is 10 metres.", proof, computed = setOf("10")))
        assertEquals(listOf(SegmentResult(Status.SUPPORTED, null)), literalProof("طول الطريق ١٠ كيلومتر [1].", proof))
        assertEquals(listOf(SegmentResult(Status.UNVERIFIED, "unit_mismatch")),
            literalProof("Le résultat change de 5 points de pourcentage [1].", "The result changed by 5 percent in the survey."))
    }

    @Test fun aSameValueInAnotherVerifiedCitationCannotLendAnIncompatibleUnit() {
        val result = literalProof("The count took 250 hours [1].", "The survey began on a winter morning.",
            "The count took 250 minutes in the automated run.")
        assertEquals(listOf(SegmentResult(Status.UNVERIFIED, "unit_mismatch")), result)
    }

    @Test fun anEndpointOrADifferentBoundCannotBePresentedAsAnExactReading() {
        val proof = "The sensor reported a range of 10–20 millimetres of rain."
        assertEquals(listOf(SegmentResult(Status.UNVERIFIED, "range_mismatch")), literalProof("It rained 20 mm [1].", proof))
        assertEquals(listOf(SegmentResult(Status.SUPPORTED, null)), literalProof("La pluie mesurait entre 10 et 20 mm [1].", proof))
        assertEquals(listOf(SegmentResult(Status.UNVERIFIED, "range_mismatch")),
            literalProof("The panel consumed more than 250 kW [1].", "The panel consumed up to 250 kilowatts."))
    }

    @Test fun aQuotedNegationDoesNotSupportAnAffirmativeFigureOrItsUncitedRestatement() {
        val proof = "The test zone did not receive 10 millimetres of rain."
        assertEquals(listOf(SegmentResult(Status.UNVERIFIED, "quote_negates_claim"), SegmentResult(Status.UNVERIFIED, "quote_negates_claim")),
            literalProof("The test zone received 10 mm [1]. It recorded 10 mm.", proof))
        assertEquals(listOf(SegmentResult(Status.SUPPORTED, null)),
            literalProof("لم تسجل المنطقة ١٠ ملم من المطر [1].", proof))
        assertEquals(listOf(SegmentResult(Status.UNVERIFIED, "quote_negates_claim")),
            literalProof("The test zone received 10 mm [1].", "La zone n’a pas reçu 10 millimètres de pluie."))
        assertEquals(listOf(SegmentResult(Status.UNVERIFIED, "quote_negates_claim")),
            literalProof("The test zone received 10 mm [1].", "The test zone didn’t receive 10 millimetres of rain."))
        assertEquals(listOf(SegmentResult(Status.SUPPORTED, null)),
            literalProof("The test zone recorded 10 mm of rain [1].", "Not only did the test zone record 10 millimetres of rain; the measurement was repeated."))
    }

    @Test fun anExplicitlyOppositeNonNumericStatementCannotSupportTheClaim() {
        assertEquals(listOf(SegmentResult(Status.UNVERIFIED, "quote_negates_claim")),
            literalProof("The station is open to visitors [1].", "The station is not open to visitors."))
        assertEquals(listOf(SegmentResult(Status.UNVERIFIED, "quote_negates_claim")),
            literalProof("Le centre est ouvert aux visiteurs [1].", "Le centre n’est pas ouvert aux visiteurs."))
        assertEquals(listOf(SegmentResult(Status.UNVERIFIED, "quote_negates_claim")),
            literalProof("المكتبة مفتوحة أمام جميع الزوار [1].", "المكتبة ليست مفتوحة أمام جميع الزوار."))
        assertEquals(listOf(SegmentResult(Status.SUPPORTED, null)),
            literalProof("The station is not open to visitors [1].", "The station is not open to visitors."))
    }
}
