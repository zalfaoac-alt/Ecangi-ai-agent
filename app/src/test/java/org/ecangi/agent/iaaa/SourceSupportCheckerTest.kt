package org.ecangi.agent.iaaa

import org.junit.Assert.*
import org.junit.Test

class SourceSupportCheckerTest {
    private val checker = SourceSupportChecker()
    private val first = "123e4567-e89b-12d3-a456-426614174000"
    private val second = "123e4567-e89b-12d3-a456-426614174001"

    private fun linked(text: String, vararg ids: String) =
        SentenceSourceLinker.Sentence(text, ids.toList(), "LINKED", null)

    @Test fun literalQuoteChecksExactOriginalSourceText() {
        val quote = "Climate changed throughout the last century."
        val result = checker.checkLiteralQuote(first, quote,
            mapOf(first to "A report says: " + quote))
        assertEquals("SUPPORTED", result.status)
        assertEquals(quote, result.quote)
        assertEquals(first, result.sourceId)
    }

    @Test fun literalQuoteNormalizesCaseAndDigits() {
        val quote = "global warming has increased in ٢٠٢٦."
        val source = "Global warming has increased in 2026."
        val result = checker.checkLiteralQuote(first, quote, mapOf(first to source))
        assertEquals("SUPPORTED", result.status)
        assertEquals(source, result.quote)
    }

    @Test fun literalQuoteDoesNotConsultUncitedSources() {
        val quote = "A different source records this longer claim."
        val result = checker.checkLiteralQuote(first, quote, mapOf(second to quote))
        assertEquals("UNSUPPORTED", result.status)
        assertEquals("unknown_source", result.reason)
    }

    @Test fun shortCitationAfterNormalizationIsRejected() {
        val quote = "أَ".repeat(19)
        val result = checker.checkLiteralQuote(first, quote, mapOf(first to quote))
        assertEquals("UNSUPPORTED", result.status)
        assertEquals("quote_too_short", result.reason)
    }

    @Test fun exactlyTwentyNormalizedCharactersCanMatch() {
        val quote = "a".repeat(20)
        val result = checker.checkLiteralQuote(first, quote, mapOf(first to quote))
        assertEquals("SUPPORTED", result.status)
        assertEquals(quote, result.quote)
    }

    @Test fun arabicHamzasAndDiacriticsNormalizeToSourceExcerpt() {
        val quote = "إِنَّ الإنسان يؤثّر على المناخ بدرجة كبيرة."
        val source = "ان الانسان يؤثر علي المناخ بدرجة كبيرة."
        val result = checker.checkLiteralQuote(first, quote, mapOf(first to source))
        assertEquals("SUPPORTED", result.status)
        assertEquals(source, result.quote)
        assertTrue(checker.textContainsQuote("يوضح التقرير: " + source, quote))
    }

    @Test fun exactLiteralQuoteIsSupported() {
        val result = checker.check(
            linked("The result was confirmed.", first),
            mapOf(first to "Introduction. The result was confirmed. Conclusion.")
        )
        assertEquals("SUPPORTED", result.status)
        assertNull(result.reason)
        assertEquals(first, result.sourceId)
        assertEquals("The result was confirmed.", result.quote)
    }

    @Test fun differentArabicDiacriticsAndIndicDigitsAreSupported() {
        val quote = "الْعِلْمُ تَقَدَّمَ سنةَ ٢٠٢٦."
        val result = checker.check(
            linked("العلم تقدم سنة 2026.", first),
            mapOf(first to "التقرير: " + quote + " وأضيف شرح.")
        )
        assertEquals("SUPPORTED", result.status)
        assertEquals(first, result.sourceId)
        assertEquals(quote, result.quote)
    }

    @Test fun missingQuoteIsUnsupportedWithSpecificReason() {
        val result = checker.check(
            linked("Results are definitive.", first),
            mapOf(first to "The results remain preliminary.")
        )
        assertEquals("UNSUPPORTED", result.status)
        assertEquals("no_matching_quote", result.reason)
        assertNull(result.sourceId)
        assertNull(result.quote)
    }

    @Test fun UncitedSourceCannotSupplySupport() {
        val result = checker.check(
            linked("Only the other source says this.", first),
            mapOf(
                first to "Unrelated information.",
                second to "Only the other source says this."
            )
        )
        assertEquals("UNSUPPORTED", result.status)
        assertEquals("no_matching_quote", result.reason)
        assertNull(result.quote)
    }

    @Test fun emptySourceTextIsUnsupported() {
        val result = checker.check(linked("A claim.", first), mapOf(first to ""))
        assertEquals("UNSUPPORTED", result.status)
        assertEquals("no_matching_quote", result.reason)
    }

    @Test fun caseAndWhitespaceDifferencesAreNormalized() {
        val quote = "A  VERIFIED\tFACT."
        val result = checker.check(
            linked("a verified fact.", first),
            mapOf(first to "Header. " + quote + " Footer.")
        )
        assertEquals("SUPPORTED", result.status)
        assertEquals(quote, result.quote)
    }

    @Test fun easternArabicDigitsAndAlefVariantsAreNormalized() {
        val quote = "إنتاج ۲۰۲۶."
        val result = checker.check(
            linked("انتاج 2026.", first),
            mapOf(first to quote)
        )
        assertEquals("SUPPORTED", result.status)
        assertEquals(quote, result.quote)
    }

    @Test fun quotedSubstringInsideLongerWordIsNotEvidence() {
        val result = checker.check(
            linked("cat", first), mapOf(first to "catalogue")
        )
        assertEquals("UNSUPPORTED", result.status)
        assertEquals("no_matching_quote", result.reason)
    }

    @Test fun unlinkedSentenceCannotBeApproved() {
        val sentence = SentenceSourceLinker.Sentence(
            "The fact.", listOf(first), "UNVERIFIED", "unknown_source"
        )
        val result = checker.check(sentence, mapOf(first to "The fact."))
        assertEquals("UNSUPPORTED", result.status)
        assertEquals("no_matching_quote", result.reason)
    }

    @Test fun missingCitedSourceCannotBorrowAnotherSource() {
        val result = checker.check(
            linked("Verified.", first),
            mapOf(second to "Verified.")
        )
        assertEquals("UNSUPPORTED", result.status)
        assertEquals("no_matching_quote", result.reason)
    }

    @Test fun sourceIdentifierLookupIsCaseInsensitive() {
        val result = checker.check(
            linked("Proof.", first.uppercase()),
            mapOf(first to "Proof.")
        )
        assertEquals("SUPPORTED", result.status)
        assertEquals(first.uppercase(), result.sourceId)
        assertEquals("Proof.", result.quote)
    }

    @Test fun emptySentenceOrMissingSourceIdsCannotBeSupported() {
        val blank = checker.check(linked("", first), mapOf(first to "any text"))
        val noIds = checker.check(linked("any text"), mapOf(first to "any text"))
        assertEquals("UNSUPPORTED", blank.status)
        assertEquals("UNSUPPORTED", noIds.status)
        assertEquals("no_matching_quote", blank.reason)
        assertEquals("no_matching_quote", noIds.reason)
    }

    @Test fun quoteEndingWithColonIsIncomplete() {
        val quote = "The official report introduces the following findings:"
        val result = checker.checkLiteralQuote(first, quote, mapOf(first to quote))
        assertEquals("UNSUPPORTED", result.status)
        assertEquals("quote_incomplete", result.reason)
    }

    @Test fun completeQuoteWithColonInsideIsAccepted() {
        val quote = "Report summary: temperatures increased throughout the decade."
        val result = checker.checkLiteralQuote(first, quote, mapOf(first to quote))
        assertEquals("SUPPORTED", result.status)
    }

    @Test fun literalExcerptCannotTrimAnImmediateExplicitNegation() {
        val selected = "receive 10 millimetres of rain."
        val omitted = checker.checkLiteralQuote(first, selected,
            mapOf(first to "The area did not $selected"))
        assertEquals("UNSUPPORTED", omitted.status)
        assertEquals("quote_omits_negation", omitted.reason)
        val full = "The area did not $selected"
        assertEquals("SUPPORTED", checker.checkLiteralQuote(first, full, mapOf(first to full)).status)
    }

    @Test fun anAffirmativeOccurrenceMaySupplyTheSameVerbatimExcerpt() {
        val selected = "receive 10 millimetres of rain."
        val mixed = "Area A did not $selected Area B did $selected"
        assertEquals("SUPPORTED", checker.checkLiteralQuote(first, selected, mapOf(first to mixed)).status)
    }
}
