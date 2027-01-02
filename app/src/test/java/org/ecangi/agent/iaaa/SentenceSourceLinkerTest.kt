package org.ecangi.agent.iaaa

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SentenceSourceLinkerTest {
    private val linker = SentenceSourceLinker()
    private val first = "123e4567-e89b-12d3-a456-426614174000"
    private val second = "123e4567-e89b-12d3-a456-426614174001"
    private val unknown = "123e4567-e89b-12d3-a456-426614174999"

    @Test fun recognizedSourceMakesSentenceLinked() {
        val result = linker.link("A supported fact [source:" + first + "].", setOf(first))
        assertEquals(1, result.size)
        assertEquals("A supported fact.", result.single().text)
        assertEquals(listOf(first), result.single().sourceIds)
        assertEquals("LINKED", result.single().status)
        assertNull(result.single().reason)
    }

    @Test fun sentenceWithoutSourceIsUnverifiedWithNoSourceReason() {
        val result = linker.link("An unsupported claim!", setOf(first))
        assertEquals("An unsupported claim!", result.single().text)
        assertEquals(emptyList<String>(), result.single().sourceIds)
        assertEquals("UNVERIFIED", result.single().status)
        assertEquals("no_source", result.single().reason)
    }

    @Test fun unknownUuidIsUnverifiedWithUnknownSourceReason() {
        val result = linker.link("Unlisted citation [source:" + unknown + "]?", setOf(first))
        assertEquals("Unlisted citation?", result.single().text)
        assertEquals(listOf(unknown), result.single().sourceIds)
        assertEquals("UNVERIFIED", result.single().status)
        assertEquals("unknown_source", result.single().reason)
    }

    @Test fun arabicQuestionMarkAndUrduFullStopSplitSentences() {
        val input = "هل الخبر صحيح [source:" + first + "]؟ " +
            "الخبر الثاني [source:" + second + "]۔ " +
            "جملة بلا مصدر"
        val result = linker.link(input, setOf(first, second))
        assertEquals(listOf("هل الخبر صحيح؟", "الخبر الثاني۔", "جملة بلا مصدر"),
            result.map { it.text })
        assertEquals(listOf("LINKED", "LINKED", "UNVERIFIED"), result.map { it.status })
        assertEquals("no_source", result.last().reason)
    }

    @Test fun emptyAndWhitespaceOnlyAnswersYieldNoSentences() {
        assertTrue(linker.link("", setOf(first)).isEmpty())
        assertTrue(linker.link("  \n\t  ", emptySet()).isEmpty())
    }

    @Test fun multipleKnownIdentifiersInOneSentenceAreLinked() {
        val input = "Two references [source:" + first + "] [source:" + second + "]."
        val result = linker.link(input, setOf(first, second))
        assertEquals(1, result.size)
        assertEquals("Two references.", result.single().text)
        assertEquals(listOf(first, second), result.single().sourceIds)
        assertEquals("LINKED", result.single().status)
        assertNull(result.single().reason)
    }

    @Test fun unknownIdAmongMultipleIdsMakesSentenceUnverified() {
        val input = "Mixed citations [source:" + first + "] [source:" + unknown + "]."
        val result = linker.link(input, setOf(first))
        assertEquals("Mixed citations.", result.single().text)
        assertEquals(listOf(first, unknown), result.single().sourceIds)
        assertEquals("UNVERIFIED", result.single().status)
        assertEquals("unknown_source", result.single().reason)
    }

    @Test fun newlineAndAllLatinSeparatorsAreSupported() {
        val text = "First [source:" + first + "]. Second!\nThird? Fourth."
        val result = linker.link(text, setOf(first))
        assertEquals(listOf("First.", "Second!", "Third?", "Fourth."),
            result.map { it.text })
        assertEquals(listOf("LINKED", "UNVERIFIED", "UNVERIFIED", "UNVERIFIED"),
            result.map { it.status })
    }

    @Test fun repeatedSourceTagsAreRemovedButIdentifierIsDeduplicated() {
        val input = "Repeated [source:" + first + "], again [source:" + first + "]."
        val result = linker.link(input, setOf(first))
        assertEquals("Repeated , again.", result.single().text)
        assertEquals(listOf(first), result.single().sourceIds)
        assertEquals("LINKED", result.single().status)
    }

    @Test fun malformedSourceTagCannotLinkToKnownSource() {
        val result = linker.link("Invalid [source:not-a-uuid].", setOf(first))
        assertEquals("Invalid.", result.single().text)
        assertEquals(listOf("not-a-uuid"), result.single().sourceIds)
        assertEquals("UNVERIFIED", result.single().status)
        assertEquals("unknown_source", result.single().reason)
    }
    @Test fun sourceTagAfterPeriodLinksPreviousSentence() {
        val result = linker.link("حقيقة.[source:" + first + "]", setOf(first))
        assertEquals(1, result.size)
        assertEquals("حقيقة.", result.single().text)
        assertEquals(listOf(first), result.single().sourceIds)
        assertEquals("LINKED", result.single().status)
        assertNull(result.single().reason)
    }

    @Test fun unknownSourceTagAfterPeriodMarksPreviousSentenceUnverified() {
        val result = linker.link("حقيقة.[source:" + unknown + "]", setOf(first))
        assertEquals(1, result.size)
        assertEquals("حقيقة.", result.single().text)
        assertEquals(listOf(unknown), result.single().sourceIds)
        assertEquals("UNVERIFIED", result.single().status)
        assertEquals("unknown_source", result.single().reason)
    }

    @Test fun orphanTagIsRetainedWithoutAVisibleSentence() {
        val result = linker.link("[source:" + first + "]", setOf(first))
        assertEquals(1, result.size)
        assertEquals("", result.single().text)
        assertEquals(listOf(first), result.single().sourceIds)
        assertEquals("UNVERIFIED", result.single().status)
        assertEquals("no_sentence", result.single().reason)
    }

    @Test fun punctuationInsideUnknownTagDoesNotDropIdentifier() {
        val result = linker.link("Fact.[source:not.a-uuid]", setOf(first))
        assertEquals(1, result.size)
        assertEquals("Fact.", result.single().text)
        assertEquals(listOf("not.a-uuid"), result.single().sourceIds)
        assertEquals("UNVERIFIED", result.single().status)
        assertEquals("unknown_source", result.single().reason)
    }

}
