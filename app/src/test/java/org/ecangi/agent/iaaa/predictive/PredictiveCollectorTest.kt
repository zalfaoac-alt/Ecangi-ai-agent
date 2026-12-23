package org.ecangi.agent.iaaa.predictive

import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.creative.InsightModule
import org.ecangi.agent.iaaa.predictive.PredictiveFixture.Companion.signal
import org.ecangi.agent.iaaa.radar.RadarModule
import org.ecangi.agent.iaaa.screen.ScreenPolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.time.Instant
import java.util.concurrent.CancellationException

class PredictiveCollectorTest {
    @get:Rule val dir = TemporaryFolder()
    private val fixture by lazy { PredictiveFixture(dir.root) }
    @After fun resume() = ScreenPolicy.resume(byOwner = true)

    @Test fun anUnavailableSourceIsStatedAndNeverLooksEmpty() = runBlocking {
        fixture.consent(radar = true)
        fixture.evidence.promises = { null }
        fixture.evidence.radar = { error("damaged") }
        val both = setOf(PredictiveLimit.PROMISES_UNAVAILABLE, PredictiveLimit.RADAR_UNAVAILABLE)
        assertEquals(both, fixture.scan()?.limits)
        fixture.evidence.promises = { listOf(signal("a")) }
        fixture.evidence.radar = { emptyList() }
        fixture.registry.setEnabled(PROMISES_SOURCE, false)
        fixture.registry.setEnabled(RadarModule.ID, false)
        val off = requireNotNull(fixture.scan())
        assertEquals(both, off.limits)
        assertTrue(off.cards.isEmpty())
    }

    @Test fun missingInsightOrMemoryIsStatedWithoutPublishingCards() = runBlocking {
        fixture.consent()
        val row = signal("a")
        fixture.evidence.promises = { listOf(row) }
        fixture.evidence.memoryReady = false
        assertEquals(setOf(PredictiveLimit.MEMORY_UNAVAILABLE), fixture.scan()?.limits)
        fixture.evidence.duringReview = { error("vault damaged") }
        val damaged = requireNotNull(fixture.scan())
        assertEquals(setOf(PredictiveLimit.MEMORY_UNAVAILABLE), damaged.limits)
        assertTrue(damaged.cards.isEmpty())
        fixture.registry.setEnabled(InsightModule.ID, false)
        assertEquals(setOf(PredictiveLimit.INSIGHT_UNAVAILABLE), fixture.scan()?.limits)
    }

    @Test fun evidenceThatChangesOnceIsReadAgainAndTwiceIsReported() = runBlocking {
        fixture.consent()
        fixture.evidence.promises = { read -> listOf(signal(if (read == 1) "old" else "new")).fixed() }
        assertEquals(listOf("Document new"), fixture.scan()?.cards?.single()?.titles)
        fixture.evidence.promises = { read -> listOf(signal("v$read")).fixed() }
        assertTrue(runCatching { fixture.scan() }.exceptionOrNull() is PredictiveEvidenceChanged)
    }

    @Test fun aPartialRadarScanKeepsItsCardsAndSaysSo() = runBlocking {
        fixture.consent(promises = false, radar = true)
        val row = signal("a")
        fixture.evidence.radar = { listOf(row) }
        fixture.evidence.radarPartial = true
        val result = requireNotNull(fixture.scan())
        assertEquals(1, result.cards.size)
        assertEquals(setOf(PredictiveLimit.RADAR_PARTIAL), result.limits)
    }

    @Test fun afterStopNoSourceIsReadAgainAndTheResultNoLongerHolds() = runBlocking {
        val row = signal("a")
        fixture.evidence.promises = { listOf(row) }
        fixture.consent(radar = true)
        val result = requireNotNull(fixture.scan())
        var reads = 0
        fixture.evidence.promises = { reads++; listOf(row) }
        fixture.evidence.radar = { reads++; emptyList() }
        val collector = PredictiveCollector(fixture.evidence)
        assertTrue(collector.stillHolds(result) { true })
        assertEquals(2, reads)
        val stopped = runCatching { collector.stillHolds(result) { false } }
        assertTrue(stopped.exceptionOrNull() is CancellationException)
        assertEquals("nothing was read after the stop", 2, reads)
    }

    /** The same saved row on every read, so only its identity can differ between reads. */
    private fun List<Signal>.fixed() = map { row ->
        row.copy(observedAt = START, evidence = row.evidence.map { it.copy(observedAt = START) })
    }

    private companion object { val START: Instant = Instant.parse("2026-12-01T00:00:00Z") }
}
