package org.ecangi.agent.iaaa.cite

import org.ecangi.agent.iaaa.cite.CitedAnswerVerifier.Citation
import org.ecangi.agent.iaaa.cite.CitedAnswerVerifier.Mode
import org.ecangi.agent.iaaa.cite.CitedAnswerVerifier.Status
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CitedAnswerVerifierTest {
    private val sourceA = "11111111-1111-4111-8111-111111111111"
    private val quoteA = "As of 2025, Greater Beirut has a population of 2.4 million."
    private val quoteB = "The metropolitan area covers 200 square kilometres."
    private val sources = mapOf(sourceA to "Intro.\n\n$quoteA\n\n$quoteB\n\nMore text.")
    /** Test double: verbatim containment, mirroring SourceSupportChecker's contract. */
    private val check = object : CitedAnswerVerifier.QuoteCheck {
        override fun reasonOrNull(sourceId: String, quote: String): String? {
            val text = sources[sourceId] ?: return "unknown_source"
            return if (text.contains(quote)) null else "no_matching_quote"
        }

        override fun provesVerbatimStatement(sourceId: String, originalQuote: String, assertion: String) =
            sources[sourceId]?.let { VerbatimPassageProof.matches(VerbatimPassageProof.blocks(it), originalQuote, assertion) } == true
    }

    private fun verify(answer: String, citations: List<Citation>, tools: Boolean = true,
                       mode: Mode = Mode.RESEARCH, computed: Set<String> = emptySet()) =
        CitedAnswerVerifier.verify(mode, tools, answer, citations, check, computed)

    @Test fun translatedSentenceKeepsTheQuoteButIsNotVerified() {
        val r = verify("يبلغ عدد سكان بيروت الكبرى 2.4 مليون عام 2025 [1].",
            listOf(Citation(1, sourceA, quoteA)))
        assertEquals(Status.UNVERIFIED, r.segments.single().status)
        assertEquals(0, r.supportedCount)
        assertEquals(quoteA, r.validCitations.getValue(1).quote)
    }

    @Test fun numberAbsentFromQuoteIsUnverified() {
        val r = verify("Greater Beirut has 3.5 million people [1].", listOf(Citation(1, sourceA, quoteA)))
        assertEquals(Status.UNVERIFIED, r.segments.single().status)
        assertEquals("number_not_in_quote", r.segments.single().reason)
    }

    @Test fun fabricatedQuoteDoesNotInvalidateAnIndependentExactPassage() {
        val r = verify("$quoteA [1] It is old [2].",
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

    @Test fun identicalDuplicateBindingsDoNotDuplicateTheDisplayedQuote() {
        val r = verify("$quoteA [1]", listOf(Citation(1, sourceA, quoteA), Citation(1, sourceA, quoteA)))
        assertEquals(Status.SUPPORTED, r.segments.single().status)
        assertEquals(quoteA, r.validCitations.getValue(1).quote)
        assertTrue(r.citationFailures.isEmpty())
    }

    @Test fun missingQuoteOrSourceIsReported() {
        assertEquals("missing_quote", verify("A [1].", listOf(Citation(1, sourceA, null))).segments.single().reason)
        assertEquals("missing_source_id", verify("A [1].", listOf(Citation(1, " ", quoteA))).segments.single().reason)
    }

    @Test fun uncitedResearchProseDoesNotImplyEvidence() {
        val r = verify("Here is what I found. The city has 9 districts.", emptyList())
        assertEquals(listOf(Status.UNVERIFIED, Status.UNVERIFIED), r.segments.map { it.status })
        assertEquals("uncited_statement", r.segments[0].reason)
        assertEquals("uncited_number", r.segments[1].reason)
    }

    private val resolving = object : CitedAnswerVerifier.QuoteCheck {
        override fun reasonOrNull(sourceId: String, quote: String) = check.reasonOrNull(sourceId, quote)
        override fun sourceFor(quote: String) = sources.keys.firstOrNull { sources.getValue(it).contains(quote) }
    }

    @Test fun missingSourceIdCanShowTheQuoteButCannotProveTheClaim() {
        val r = CitedAnswerVerifier.verify(Mode.RESEARCH, true, "Greater Beirut has 2.4 million people [1].",
            listOf(Citation(1, null, quoteA)), resolving)
        assertEquals(Status.UNVERIFIED, r.segments.single().status)
        assertEquals(sourceA, r.validCitations.getValue(1).sourceId)
        assertTrue(r.rejected.isEmpty())
    }

    @Test fun wrongSourceIdCanShowEvidenceButCannotProveTheClaim() {
        val r = CitedAnswerVerifier.verify(Mode.RESEARCH, true, "Beirut has 2.4 million [1]. It is old [2].",
            listOf(Citation(1, "not-a-page", quoteA), Citation(2, null, "Beirut was founded long ago by sailors.")), resolving)
        assertEquals(listOf(Status.UNVERIFIED, Status.UNVERIFIED), r.segments.map { it.status })
        assertEquals(sourceA, r.validCitations.getValue(1).sourceId)
        assertEquals("missing_source_id", r.citationFailures.getValue(2))
        assertEquals(Citation(2, null, "Beirut was founded long ago by sailors."), r.rejected.getValue(2))
    }

    @Test fun summaryDoesNotInheritProofFromTheExactPassage() {
        val r = verify("$quoteA [1] So in 2025 it held 2.4 million.",
            listOf(Citation(1, sourceA, quoteA)))
        assertEquals(listOf(Status.SUPPORTED, Status.UNVERIFIED), r.segments.map { it.status })
        assertEquals(2, r.factualCount)
        assertEquals(1, r.supportedCount)
    }

    @Test fun summaryWithANewNumberStaysUnverified() {
        val r = verify("Greater Beirut has 2.4 million people [1]. So it doubled to 4.8 million.",
            listOf(Citation(1, sourceA, quoteA)))
        assertEquals(Status.UNVERIFIED, r.segments[1].status)
        assertEquals("uncited_number", r.segments[1].reason)
    }

    @Test fun tableNumbersDoNotIndependentlyProveRows() {
        val r = verify("| City | People |\n|---|---|\n| Beirut | 2.4 million [1] |\n| Tripoli | 0.7 million |",
            listOf(Citation(1, sourceA, quoteA)))
        assertEquals(listOf(Status.UNVERIFIED, Status.UNVERIFIED, Status.UNVERIFIED), r.segments.map { it.status })
    }

    @Test fun arithmeticResultAloneDoesNotProveNarrativeClaim() {
        val r = verify("That is 4.8 million for two such cities [1].", listOf(Citation(1, sourceA, quoteA)),
            computed = setOf("4.8"))
        assertEquals(Status.UNVERIFIED, r.segments.single().status)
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

    @Test fun listNumberIsNotTreatedAsAClaimButProseStillNeedsProof() {
        val r = verify("1. Beirut is the capital [1].", listOf(Citation(1, sourceA, quoteA)))
        assertEquals(Status.UNVERIFIED, r.segments.single().status)
        assertEquals("verbatim_statement_not_proven", r.segments.single().reason)
    }

    @Test fun plainTextKeepsParagraphsAndListLines() {
        val r = verify("Hello! I can help.\n\n- Search the web [1].\n- Read pages.", listOf(Citation(1, sourceA, quoteA)))
        assertEquals("Hello! I can help.\n\n- Search the web.\n- Read pages.", r.plainText)
    }

    @Test fun plainTextRemovesMarkers() {
        val r = verify("Beirut is large [1]. Yes.", listOf(Citation(1, sourceA, quoteA)))
        assertEquals("Beirut is large. Yes.", r.plainText)
    }

    @Test fun sameMarkerCannotBindDistinctExcerptsAsOneProof() {
        val r = verify("Beirut has 2.4 million people [1]. Its area is 200 square kilometres [1].",
            listOf(Citation(1, sourceA, quoteA), Citation(1, sourceA, quoteB)))
        assertEquals(listOf(Status.UNVERIFIED, Status.UNVERIFIED), r.segments.map { it.status })
        assertEquals(Citation(1, sourceA, quoteA), r.validCitations.getValue(1))
        assertTrue(r.rejected.isEmpty())
    }

    @Test fun repeatedMarkerWithAnInventedAlternativeCannotSupportEitherClaim() {
        val r = verify("Beirut has 2.4 million people [1]. Its area is 900 square kilometres [1].",
            listOf(Citation(1, sourceA, "The area is 900 square kilometres."), Citation(1, sourceA, quoteA)))
        assertEquals(listOf(Status.UNVERIFIED, Status.UNVERIFIED), r.segments.map { it.status })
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

    @Test fun roundedFigureAloneDoesNotProveTheClaim() {
        val accepting = CitedAnswerVerifier.QuoteCheck { _, _ -> null }
        val r = CitedAnswerVerifier.verify(CitedAnswerVerifier.Mode.RESEARCH, true,
            "Lebanon has about 5.9 million people [1].",
            listOf(Citation(1, sourceA, "Lebanon 2026 population is estimated at 5,897,467 people.")), accepting)
        assertEquals(Status.UNVERIFIED, r.segments.single().status)
    }

    @Test fun figuresElsewhereOnAPageCannotProveThisAssertion() {
        val pageCheck = object : CitedAnswerVerifier.QuoteCheck {
            override fun reasonOrNull(sourceId: String, quote: String) = check.reasonOrNull(sourceId, quote)
            override fun pageNumbers(sourceId: String) = setOf("2019", "433249", "7")
        }
        val ok = CitedAnswerVerifier.verify(CitedAnswerVerifier.Mode.RESEARCH, true,
            "In 2019 Beirut had 433,249 residents and 2.4 million in the metro area [1].",
            listOf(Citation(1, sourceA, quoteA)), pageCheck)
        assertEquals(Status.UNVERIFIED, ok.segments.single().status)
        val small = CitedAnswerVerifier.verify(CitedAnswerVerifier.Mode.RESEARCH, true,
            "Greater Beirut has 2.4 million people in 7 districts [1].",
            listOf(Citation(1, sourceA, quoteA)), pageCheck)
        assertEquals(Status.UNVERIFIED, small.segments.single().status)
    }

    @Test fun datePartsElsewhereCannotProveTheCombinedDate() {
        val pageCheck = object : CitedAnswerVerifier.QuoteCheck {
            override fun reasonOrNull(sourceId: String, quote: String) = check.reasonOrNull(sourceId, quote)
            override fun pageNumbers(sourceId: String) = setOf("16", "2026")
        }
        val r = CitedAnswerVerifier.verify(CitedAnswerVerifier.Mode.RESEARCH, true,
            "On 16 September 2026 Greater Beirut had 2.4 million people [1]. The figure dates from 2026.",
            listOf(Citation(1, sourceA, quoteA)), pageCheck)
        assertEquals(listOf(Status.UNVERIFIED, Status.UNVERIFIED), r.segments.map { it.status })
    }

    @Test fun swappedCitationNumbersDoNotProveEitherStatement() {
        val r = verify("Beirut has 2.4 million people [2]. Its area is 200 square kilometres [1].",
            listOf(Citation(1, sourceA, quoteA), Citation(2, sourceA, quoteB)))
        assertEquals(listOf(Status.UNVERIFIED, Status.UNVERIFIED), r.segments.map { it.status })
        assertEquals("number_not_in_quote", r.segments[0].reason)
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
