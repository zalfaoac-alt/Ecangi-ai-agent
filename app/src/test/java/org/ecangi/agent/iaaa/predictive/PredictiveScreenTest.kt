package org.ecangi.agent.iaaa.predictive

import org.ecangi.agent.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate

class PredictiveScreenTest {
    @Test fun projectionAndEvidenceHaveDifferentLabelsAndEveryKindHasASeparateDescription() {
        assertEquals(PredictionKind.entries.size, PredictionKind.entries.map(::predictionLabel).distinct().size)
        assertEquals(R.string.predictive_hypothesis, confidenceLabel(Confidence.HYPOTHESIS))
        assertNotEquals(confidenceLabel(Confidence.SOURCE_BACKED), confidenceLabel(Confidence.HYPOTHESIS))
        assertEquals(EvidenceKind.entries.size, EvidenceKind.entries.map(::evidenceLabel).distinct().size)
    }

    private val seen = Instant.parse("2026-12-22T12:00:00Z")
    private val card = Prediction("id", PredictionKind.DEADLINE_OVERLAP, listOf("Send draft", "Apply"),
        LocalDate.parse("2026-12-24"), 80, Confidence.HYPOTHESIS, Urgency.IMMINENT,
        listOf(SignalEvidence("gmail:t/m", "I will send it", seen, EvidenceKind.RECORDED)))
    private fun result(batch: PredictionBatch, vararg limits: PredictiveLimit) =
        PredictiveResult(PredictiveLease(PredictiveConsent(), emptyMap()), seen, batch, limits.toSet())

    @Test fun hiddenItemsAndUnavailableSourcesAreAlwaysStated() {
        val lines = PredictiveContent.summary(result(PredictionBatch(listOf(card), emptySet(), 7, 3),
            *PredictiveLimit.entries.toTypedArray()))
        assertEquals("Dec 22, 2026, 2:00 PM", lines.first().arg)
        assertEquals(PredictiveLimit.entries.map(::limitLabel),
            lines.filter { it.look == PredictiveLook.ERROR }.map { it.text })
        assertEquals(PredictiveLimit.entries.size, PredictiveLimit.entries.map(::limitLabel).distinct().size)
        assertEquals(7, lines.single { it.tag == "predictive-hidden-overdue" }.arg)
        assertEquals(3, lines.single { it.tag == "predictive-hidden-upcoming" }.arg)
    }

    @Test fun emptyIsClaimedOnlyWhenEverySelectedSourceWasRead() {
        fun texts(result: PredictiveResult) = PredictiveContent.summary(result).map { it.text }
        assertTrue(R.string.predictive_empty in texts(result(PredictionBatch())))
        assertFalse(R.string.predictive_empty in texts(result(PredictionBatch(), PredictiveLimit.RADAR_UNAVAILABLE)))
        assertFalse(R.string.predictive_empty in texts(result(PredictionBatch(listOf(card)))))
    }

    @Test fun aCardShowsItsHypothesisLabelDateAndExactSavedEvidence() {
        val lines = PredictiveContent.card(card)
        assertEquals(PredictiveLook.TITLE, lines.first().look)
        assertEquals(R.string.predictive_overlap, lines.first().text)
        assertEquals(R.string.predictive_hypothesis, lines[1].text)
        assertEquals(listOf("Send draft", "Apply"), lines.filter { it.text == null }.map { it.saved })
        assertEquals(listOf("2026-12-24", 80), lines.mapNotNull { it.arg })
        val evidence = PredictiveContent.evidence(card)
        assertEquals(R.string.predictive_recorded_evidence, evidence.first().text)
        assertEquals(listOf("I will send it", "gmail:t/m", "Dec 22, 2026, 2:00 PM"), evidence.drop(1).map { it.saved })
    }

    @Test fun eachChoiceChangesOnlyItselfAndDailyNeedsASource() {
        val none = PredictiveSelection(promises = false, radar = false, daily = false)
        val (promises, radar, daily) = PredictiveContent.sources(none, idle = true)
        assertTrue(promises.enabled && radar.enabled)
        assertFalse(daily.enabled)
        assertEquals(none.copy(promises = true), promises.choose(true))
        assertEquals(none.copy(radar = true), radar.choose(true))
        val ready = PredictiveContent.sources(none.copy(radar = true), idle = true).last()
        assertTrue(ready.enabled)
        assertEquals(none.copy(radar = true, daily = true), ready.choose(true))
        assertTrue(PredictiveContent.sources(none.copy(radar = true), idle = false).none { it.enabled })
    }
}
