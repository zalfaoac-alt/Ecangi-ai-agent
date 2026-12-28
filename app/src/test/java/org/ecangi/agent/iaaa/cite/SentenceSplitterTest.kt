package org.ecangi.agent.iaaa.cite

import org.junit.Assert.assertEquals
import org.junit.Test

class SentenceSplitterTest {
    @Test fun markersAfterFullStopStayWithTheirSentence() {
        assertEquals(listOf("Beirut is the capital. [1]", "It is on the coast.[2][3]", "Done"),
            SentenceSplitter.split("Beirut is the capital. [1] It is on the coast.[2][3] Done"))
    }

    @Test fun decimalPointIsNotABoundary() {
        assertEquals(listOf("Greater Beirut has 2.4 million people [1]."),
            SentenceSplitter.split("Greater Beirut has 2.4 million people [1]."))
    }

    @Test fun arabicQuestionMarkAndNewlinesSplit() {
        assertEquals(listOf("ما العاصمة؟", "بيروت [1]."),
            SentenceSplitter.split("ما العاصمة؟\nبيروت [1]."))
    }

    @Test fun numberedListItemIsOneSentence() {
        assertEquals(listOf("1. First point.", "2. Second point."),
            SentenceSplitter.split("1. First point.\n2. Second point."))
    }

    @Test fun tableRowIsOneStatementAndSeparatorIsDropped() {
        assertEquals(listOf("| A. B | 2.4 |", "| C | 3. 5 |"),
            SentenceSplitter.split("| A. B | 2.4 |\n|---|---|\n| C | 3. 5 |"))
    }

    @Test fun fencedCodeIsNotChecked() {
        assertEquals(listOf("Run this.", "Done."), SentenceSplitter.split("Run this.\n```\nx = 42. y = 7.\n```\nDone."))
    }

    @Test fun boldClosingAfterFullStopSplits() {
        assertEquals(listOf("**Note.**", "Next part."), SentenceSplitter.split("**Note.** Next part."))
    }

    @Test fun punctuationOnlyFragmentsAreDropped() {
        assertEquals(listOf("Hello."), SentenceSplitter.split("Hello.\n\n---\n"))
    }

    @Test fun tildeFencesKeepCodeOutOfFactualClaims() {
        assertEquals(listOf("Before.", "After."),
            SentenceSplitter.split("Before.\n~~~text\nSynthetic code 999.\n~~~\nAfter."))
    }

    @Test fun shorterInnerFenceDoesNotCloseLongerFence() {
        assertEquals(listOf("Before.", "After."),
            SentenceSplitter.split("Before.\n````text\n```\nSynthetic code 999.\n```\n````\nAfter."))
    }

    @Test fun markerWithTrailingTextDoesNotCloseFenceOrHideRealProse() {
        assertEquals(listOf("Before.", "After."),
            SentenceSplitter.split("Before.\n```text\n``` not a close\nSynthetic code 999.\n```\nAfter."))
    }
}
