package org.ecangi.agent.iaaa

import org.junit.Assert.*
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

    @Test fun emptySourceTextLeavesCitationUnsupported() {
        val result = flow.evaluate("Claim.[source:" + first + "]", mapOf(first to ""))
        assertEquals(AnswerSourceFlow.Status.LINKED_UNSUPPORTED, result.single().status)
        assertEquals("no_matching_quote", result.single().reason)
    }
}
