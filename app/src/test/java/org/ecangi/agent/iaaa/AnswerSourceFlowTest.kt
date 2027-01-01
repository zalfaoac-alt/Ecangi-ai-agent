package org.ecangi.agent.iaaa

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.util.concurrent.CancellationException

class AnswerSourceFlowTest {
    private val flow = AnswerSourceFlow()
    private val first = "123e4567-e89b-12d3-a456-426614174000"
    private val second = "123e4567-e89b-12d3-a456-426614174001"

    @Test fun completeSupportedAnswerReturnsQuoteAndSourceId() {
        val answer = "Evidence is confirmed.[source:" + first + "]"
        val lines = flow.evaluate(answer, mapOf(first to "Evidence is confirmed."))
        assertEquals(1, lines.size)
        assertEquals("Evidence is confirmed.", lines.single().text)
        assertEquals(AnswerSourceFlow.Status.SUPPORTED, lines.single().status)
        assertEquals(first, lines.single().sourceId)
        assertEquals("Evidence is confirmed.", lines.single().quote)
    }

    @Test fun untaggedSentenceIsVisibleAndUnverified() {
        val lines = flow.evaluate("A fact without a tag.", mapOf(first to "A fact without a tag."))
        assertEquals(1, lines.size)
        assertEquals("A fact without a tag.", lines.single().text)
        assertEquals(AnswerSourceFlow.Status.UNVERIFIED, lines.single().status)
        assertEquals("no_source", lines.single().reason)
        assertNull(lines.single().quote)
    }

    @Test fun sourceThatWasNotCitedCannotSupportTheSentence() {
        val answer = "Fact in a different page.[source:" + first + "]"
        val lines = flow.evaluate(answer, mapOf(
            first to "Other information.",
            second to "Fact in a different page."
        ))
        assertEquals(1, lines.size)
        assertEquals(AnswerSourceFlow.Status.LINKED_UNSUPPORTED, lines.single().status)
        assertEquals("no_matching_quote", lines.single().reason)
        assertNull(lines.single().quote)
    }

    @Test fun emptyAnswerReturnsNoSentences() {
        assertTrue(flow.evaluate("", mapOf(first to "Anything.")).isEmpty())
        assertTrue(flow.evaluate("  \n ", emptyMap()).isEmpty())
    }

    @Test fun mixedSupportedAndUnsupportedSentencesAreNotDropped() {
        val answer = "Known.[source:" + first + "] Unknown.[source:" + first + "] Untagged!"
        val lines = flow.evaluate(answer, mapOf(first to "Known."))
        assertEquals(listOf("Known.", "Unknown.", "Untagged!"), lines.map { it.text })
        assertEquals(listOf(
            AnswerSourceFlow.Status.SUPPORTED,
            AnswerSourceFlow.Status.LINKED_UNSUPPORTED,
            AnswerSourceFlow.Status.UNVERIFIED
        ), lines.map { it.status })
    }

    @Test fun consecutiveTagsAfterPunctuationAttachToThePreviousSentence() {
        val answer = "Alpha.[source:" + first + "][source:" + second + "] Beta."
        val lines = flow.evaluate(answer, mapOf(first to "Alpha.", second to "Another fact."))
        assertEquals(listOf("Alpha.", "Beta."), lines.map { it.text })
        assertEquals(AnswerSourceFlow.Status.SUPPORTED, lines[0].status)
        assertEquals(first, lines[0].sourceId)
        assertEquals(AnswerSourceFlow.Status.UNVERIFIED, lines[1].status)
    }

    @Test fun markdownMarkersAreRemovedBeforeSplittingAndNeverDisplayed() {
        val answer = "## **Confirmed.**[source:" + first + "]\n## `Missing.`"
        val lines = flow.evaluate(answer, mapOf(first to "Confirmed."))
        assertEquals(listOf("Confirmed.", "Missing."), lines.map { it.text })
        assertEquals(AnswerSourceFlow.Status.SUPPORTED, lines[0].status)
        assertEquals(AnswerSourceFlow.Status.UNVERIFIED, lines[1].status)
        assertTrue(lines.none { it.text.contains("##") || it.text.contains("**") ||
            it.text.contains('`') })
    }

    @Test fun decoratedVerbatimSentenceIsSupportedWithOriginalSourceQuote() {
        val original = "The shipment arrived safely."
        val answer = "### **`" + original + "`**[source:" + first + "]"
        val result = flow.evaluate(answer, mapOf(first to "Report: " + original + " End."))
        assertEquals(1, result.size)
        assertEquals(original, result.single().text)
        assertEquals(AnswerSourceFlow.Status.SUPPORTED, result.single().status)
        assertEquals(first, result.single().sourceId)
        assertEquals(original, result.single().quote)
    }

    @Test fun plainDisplayCleaningPreservesSentenceAndRemovesFormatting() {
        val result = AnswerSourceFlow.stripMarkdown("## **First fact.**\n### `Second fact.`")
        assertEquals("First fact.\nSecond fact.", result)
    }

    @Test fun unknownCitationDoesNotBecomeLinkedFromUnrelatedSources() {
        val answer = "Claim.[source:" + first + "]"
        val lines = flow.evaluate(answer, mapOf(second to "Claim."))
        assertEquals(AnswerSourceFlow.Status.UNVERIFIED, lines.single().status)
        assertNull(lines.single().quote)
    }

    @Test fun successfulReadWebPageResultsSupplySessionSourceText() {
        val record = ToolExecutionRecord("call1", "read_web_page", true,
            """{"success":true,"sourceId":"123e4567-e89b-12d3-a456-426614174000","text":"Confirmed."}""")
        val sources = flow.sessionSources(listOf(record))
        assertEquals(mapOf(first to "Confirmed."), sources)
        val lines = flow.evaluate("Confirmed.[source:" + first + "]", sources)
        assertEquals(AnswerSourceFlow.Status.SUPPORTED, lines.single().status)
    }

    @Test fun failedNonWebAndMalformedRecordsCannotBecomeSources() {
        val bad = ToolExecutionRecord("a", "read_web_page", false,
            """{"success":true,"sourceId":"123e4567-e89b-12d3-a456-426614174000","text":"Bad"}""")
        val other = ToolExecutionRecord("b", "web_search", true,
            """{"success":true,"sourceId":"123e4567-e89b-12d3-a456-426614174000","text":"Other"}""")
        val invalid = ToolExecutionRecord("c", "read_web_page", true, "{broken")
        val noId = ToolExecutionRecord("d", "read_web_page", true,
            """{"success":true,"sourceId":null,"text":"Other"}""")
        assertTrue(flow.sessionSources(listOf(bad, other, invalid, noId)).isEmpty())
    }

    @Test fun interruptedProcessingStopsWithoutReturningPartialLines() {
        try {
            flow.evaluate("First.[source:" + first + "]", mapOf(first to "First.")) {
                throw CancellationException("stopped")
            }
            fail("Cancellation must propagate")
        } catch (_: CancellationException) { }
    }

    @Test fun structuredExactQuoteIsSupported() {
        val quote = "Temperature rose throughout the last decade."
        val decorated = """[{"text":"Updated fact: $quote","quote":"$quote","sourceId":"$first"}]"""
        val rejected = flow.verifyClaims(decorated, mapOf(first to "Report: " + quote))
        assertNull("Uncited additions must not obtain supported status", rejected.lines)
        assertTrue(rejected.displayText.contains("text_not_quote"))
        val json = """[{"text":"$quote","quote":"$quote","sourceId":"$first"}]"""
        val result = flow.verifyClaims(json, mapOf(first to "Report: " + quote))
        assertEquals(quote, result.displayText)
        assertEquals(AnswerSourceFlow.Status.SUPPORTED, result.lines!!.single().status)
        assertEquals(quote, result.lines!!.single().quote)
    }

    @Test fun structuredMissingQuotationFailsClosed() {
        val quote = "This full claim cannot be found in the original page."
        val json = """[{"text":"$quote","quote":"$quote","sourceId":"$first"}]"""
        val result = flow.verifyClaims(json, mapOf(first to "Different page text."))
        assertNull(result.lines)
        assertEquals("تعذّر التحقق من الإجابة (السبب: quote_not_found)", result.displayText)
        assertFalse(result.displayText.contains(quote))
    }

    @Test fun structuredUnknownSourceIdFailsClosedEvenIfOtherPageHasQuote() {
        val quote = "A longer claim that only the other page contains."
        val json = """[{"text":"$quote","quote":"$quote","sourceId":"$second"}]"""
        val result = flow.verifyClaims(json, mapOf(first to quote))
        assertEquals(AnswerSourceFlow.Status.UNVERIFIED, result.lines!!.single().status)
        assertEquals("unknown_source", result.lines!!.single().reason)
    }

    @Test fun malformedJsonNeverExposesRawModelText() {
        val bad = """[{"text":"Sensitive raw <data>","quote":"p","sourceId":"$first"}"""
        val result = flow.verifyClaims(bad, emptyMap())
        assertNull(result.lines)
        assertEquals("تعذّر التحقق من الإجابة (السبب: json_parse_failed)", result.displayText)
        assertFalse(result.displayText.contains("Sensitive"))
    }

    @Test fun surroundingProseIsTrimmedToJsonArray() {
        val result = flow.verifyClaims("""Before: [{"text":"Fact.","quote":null,"sourceId":null}] After.""",
            emptyMap())
        assertEquals(1, result.lines!!.size)
        assertEquals("Fact.", result.displayText)
        assertEquals(AnswerSourceFlow.Status.UNVERIFIED, result.lines!!.single().status)
    }

    @Test fun bibliographyWithPeriodsAndUrlsRemainsSingleClaim() {
        val cite = "Author A. (2026). Article v2. https://example.org/a.b?q=1.2"
        val json = org.json.JSONArray().put(org.json.JSONObject()
            .put("text", cite).put("quote", cite).put("sourceId", first)).toString()
        val result = flow.verifyClaims(json, mapOf(first to "Bibliography: " + cite))
        assertEquals(1, result.lines!!.size)
        assertEquals(cite, result.lines!!.single().text)
        assertEquals(AnswerSourceFlow.Status.SUPPORTED, result.lines!!.single().status)
    }

    @Test fun nullQuoteAndSourceRemainVisibleAsUnverified() {
        val result = flow.verifyClaims("""[{"text":"No evidence.","quote":null,"sourceId":null}]""",
            emptyMap())
        assertEquals("No evidence.", result.displayText)
        assertEquals(AnswerSourceFlow.Status.UNVERIFIED, result.lines!!.single().status)
        assertEquals("missing_quote", result.lines!!.single().reason)
    }

    @Test fun emptyStringQuoteIsUnverified() {
        val json = """[{"text":"Unbacked.","quote":"","sourceId":"$first"}]"""
        val result = flow.verifyClaims(json, mapOf(first to "Unbacked."))
        assertEquals(AnswerSourceFlow.Status.UNVERIFIED, result.lines!!.single().status)
        assertEquals("missing_quote", result.lines!!.single().reason)
    }

    @Test fun malformedClaimSchemaFailsWithoutRawText() {
        val json = """[{"text":"Internal data","quote":"word"}]"""
        val result = flow.verifyClaims(json, mapOf(first to "word"))
        assertNull(result.lines)
        assertEquals("تعذّر التحقق من الإجابة (السبب: json_parse_failed)", result.displayText)
    }

    @Test fun claimWithUrlIsNotSplitEvenWhenUnverified() {
        val text = "DOI:10.5555/a.b. https://example.org/v.1"
        val json = org.json.JSONArray().put(org.json.JSONObject()
            .put("text", text).put("quote", org.json.JSONObject.NULL)
            .put("sourceId", org.json.JSONObject.NULL)).toString()
        val result = flow.verifyClaims(json, emptyMap())
        assertEquals(1, result.lines!!.size)
        assertEquals(text, result.lines!!.single().text)
        assertEquals(AnswerSourceFlow.Status.UNVERIFIED, result.lines!!.single().status)
    }

    @Test fun structuredQuoteTooShortReturnsOnlyReason() {
        val quote = "Very short text."
        val json = """[{"text":"$quote","quote":"$quote","sourceId":"$first"}]"""
        val result = flow.verifyClaims(json, mapOf(first to quote))
        assertNull(result.lines)
        assertEquals("تعذّر التحقق من الإجابة (السبب: quote_too_short)", result.displayText)
        assertFalse(result.displayText.contains(quote))
    }

    @Test fun structuredTextMismatchReturnsOnlyReason() {
        val quote = "Climate change is significantly altering the planet."
        val json = """[{"text":"Unrelated conclusion.","quote":"$quote","sourceId":"$first"}]"""
        val result = flow.verifyClaims(json, mapOf(first to quote))
        assertNull(result.lines)
        assertEquals("تعذّر التحقق من الإجابة (السبب: text_not_quote)", result.displayText)
        assertFalse(result.displayText.contains(quote))
        assertFalse(result.displayText.contains("Unrelated conclusion."))
    }

    @Test fun structuredArabicQuoteNormalizesBeforeTextAndSourceMatching() {
        val quote = "إِنَّ الإنسان يؤثّر على المناخ بدرجة كبيرة."
        val original = "ان الانسان يؤثر علي المناخ بدرجة كبيرة."
        val decorated = org.json.JSONArray().put(org.json.JSONObject()
            .put("text", "يقول البحث: " + original).put("quote", quote)
            .put("sourceId", first)).toString()
        val rejected = flow.verifyClaims(decorated, mapOf(first to "المصدر: " + original))
        assertNull("A legacy prefix is not part of the verified quote", rejected.lines)
        assertTrue(rejected.displayText.contains("text_not_quote"))
        val json = org.json.JSONArray().put(org.json.JSONObject()
            .put("text", original).put("quote", quote)
            .put("sourceId", first)).toString()
        val result = flow.verifyClaims(json, mapOf(first to "المصدر: " + original))
        assertEquals(AnswerSourceFlow.Status.SUPPORTED, result.lines!!.single().status)
        assertEquals(original, result.lines!!.single().quote)
    }

    @Test fun fencedJsonAndUnlabeledFencesAreAccepted() {
        val json = """[{"text":"Evidence pending.","quote":null,"sourceId":null}]"""
        for (fence in listOf("```json", "```")) {
            val result = flow.verifyClaims(fence + "\n" + json + "\n```", emptyMap())
            assertEquals("Evidence pending.", result.displayText)
            assertEquals(AnswerSourceFlow.Status.UNVERIFIED, result.lines!!.single().status)
        }
    }

    @Test fun unparseableJsonNeverReturnsRawModelText() {
        val raw = "```json\n[{bad-model-secret}]\n```"
        val result = flow.verifyClaims(raw, emptyMap())
        assertNull(result.lines)
        assertEquals("تعذّر التحقق من الإجابة (السبب: json_parse_failed)", result.displayText)
        assertFalse(result.displayText.contains("bad-model-secret"))
    }

    @Test fun multipleEvidenceFailuresShowExactlyOneReason() {
        val absent = "Climate data is not on this page at all."
        val other = "Another unsupported quote from an unrelated source."
        val json = org.json.JSONArray()
            .put(org.json.JSONObject().put("text", absent).put("quote", absent)
                .put("sourceId", first))
            .put(org.json.JSONObject().put("text", "No relationship").put("quote", other)
                .put("sourceId", first)).toString()
        val result = flow.verifyClaims(json, mapOf(first to "A wholly unrelated document."))
        assertNull(result.lines)
        assertEquals("تعذّر التحقق من الإجابة (السبب: quote_not_found)", result.displayText)
        assertEquals(1, "السبب:".toRegex().findAll(result.displayText).count())
    }


    @Test fun mixedTypedFactsKeepSupportedAndMarkMismatchedQuoteUnverified() {
        val quote = "The first independent report records 500 units in its verified sample."
        val mismatch = "Ignacio fixture paraphrase that is not the quote."
        val payload = org.json.JSONArray()
            .put(org.json.JSONObject().put("type", "fact").put("text", quote)
                .put("quote", quote).put("sourceId", first))
            .put(org.json.JSONObject().put("type", "fact").put("text", mismatch)
                .put("quote", quote).put("sourceId", first)).toString()
        val result = flow.verifyClaims(payload, mapOf(first to quote))
        val lines = requireNotNull(result.lines)
        assertEquals(2, lines.size)
        assertEquals(AnswerSourceFlow.Status.SUPPORTED, lines[0].status)
        assertEquals(AnswerSourceFlow.Status.UNVERIFIED, lines[1].status)
        assertEquals("text_not_quote", lines[1].reason)
        assertTrue(result.displayText.contains(quote))
        assertTrue(result.displayText.contains(mismatch))
        assertFalse(result.displayText.contains("تعذّر التحقق"))
    }

    @Test fun allDisplayedInvalidQuotesRejectWithFirstReason() {
        val quote = "The first independent report records 500 units in its verified sample."
        val short = "Short quote."
        val payload = org.json.JSONArray()
            .put(org.json.JSONObject().put("type", "fact")
                .put("text", "Paraphrase that is not equal to its quote.")
                .put("quote", quote).put("sourceId", first))
            .put(org.json.JSONObject().put("type", "fact")
                .put("text", short).put("quote", short).put("sourceId", first)).toString()
        val result = flow.verifyClaims(payload, mapOf(first to "$quote $short"))
        assertNull(result.lines)
        assertEquals("تعذّر التحقق من الإجابة (السبب: text_not_quote)", result.displayText)
    }

    @Test fun analysisDependingOnUnverifiedFactDoesNotBecomeSupported() {
        val quote = "The first independent report records 500 units in its verified sample."
        val mismatch = "Ignacio fixture paraphrase that is not the quote."
        val analysis = "This analysis depends on an unverified premise."
        val payload = org.json.JSONArray()
            .put(org.json.JSONObject().put("type", "fact").put("text", quote)
                .put("quote", quote).put("sourceId", first))
            .put(org.json.JSONObject().put("type", "fact").put("text", mismatch)
                .put("quote", quote).put("sourceId", first))
            .put(org.json.JSONObject().put("type", "analysis").put("text", analysis)
                .put("basis", org.json.JSONArray().put(1))).toString()
        val result = flow.verifyClaims(payload, mapOf(first to quote))
        val lines = requireNotNull(result.lines)
        assertEquals(3, lines.size)
        assertEquals(AnswerSourceFlow.Status.SUPPORTED, lines[0].status)
        assertEquals(AnswerSourceFlow.Status.UNVERIFIED, lines[1].status)
        assertEquals("text_not_quote", lines[1].reason)
        assertEquals("analysis", lines[2].type)
        assertEquals(AnswerSourceFlow.Status.UNVERIFIED, lines[2].status)
        assertEquals("analysis_unsupported_basis", lines[2].reason)
        assertTrue(result.displayText.contains(analysis))
        assertFalse(result.displayText.contains("تعذّر التحقق"))
    }

    @Test fun supportedCalcDoesNotPreventRejectionOfOnlyDisplayedInvalidFact() {
        val quote = "The first independent report records 500 units in its verified sample."
        val payload = org.json.JSONArray()
            .put(org.json.JSONObject().put("type", "calc").put("expression", "100+100")
                .put("result", 200))
            .put(org.json.JSONObject().put("type", "fact")
                .put("text", "Ignacio fixture paraphrase that is not the quote.")
                .put("quote", quote).put("sourceId", first)).toString()
        val result = flow.verifyClaims(payload, mapOf(first to quote))
        assertNull(result.lines)
        assertEquals("تعذّر التحقق من الإجابة (السبب: text_not_quote)", result.displayText)
    }

    @Test fun emptySourceTextLeavesCitationUnsupported() {
        val result = flow.evaluate("Claim.[source:" + first + "]", mapOf(first to ""))
        assertEquals(AnswerSourceFlow.Status.LINKED_UNSUPPORTED, result.single().status)
        assertEquals("no_matching_quote", result.single().reason)
    }

    @Test fun reservedTruncationMarkerBecomesSafeExplicitDisplayReason() {
        val verified = flow.verifyClaims(AnswerSourceFlow.RESPONSE_TRUNCATED_MARKER, emptyMap())
        assertNull(verified.lines)
        assertEquals("تعذّر التحقق من الإجابة (السبب: response_truncated)", verified.displayText)
    }
}
