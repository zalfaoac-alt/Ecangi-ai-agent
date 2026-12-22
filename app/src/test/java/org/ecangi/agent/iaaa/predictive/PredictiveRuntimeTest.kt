package org.ecangi.agent.iaaa.predictive

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.ecangi.agent.iaaa.creative.InsightModule
import org.ecangi.agent.iaaa.modules.ModuleRegistry
import org.ecangi.agent.iaaa.predictive.PredictiveFixture.Companion.signal
import org.ecangi.agent.iaaa.radar.RadarModule
import org.ecangi.agent.iaaa.screen.ScreenPolicy
import org.ecangi.agent.iaaa.selfcheck.SelfCheckBoundary
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.time.Instant

class PredictiveRuntimeTest {
    @get:Rule val dir = TemporaryFolder()
    private val fixture by lazy { PredictiveFixture(dir.root) }
    private val runtime get() = fixture.runtime
    @After fun resume() = ScreenPolicy.resume(byOwner = true)

    @Test fun sourceGenerationChangesAndStopResumeInvalidateTheWholeLease() {
        val consent = PredictiveConsent("a", true, true, true)
        val enabled = ModuleRegistry.OperationGeneration(3, 0)
        val generations = mapOf(PredictiveModule.ID to enabled, "composio" to enabled, "radar" to enabled)
        val lease = PredictiveLease(consent, generations)
        assertTrue(lease.matches(consent) { generations[it] })
        assertFalse(lease.matches(consent.copy(token = "b")) { generations[it] })
        assertFalse(lease.matches(consent) { if (it == "composio") null else generations[it] })
        assertFalse(lease.matches(consent) {
            if (it == "radar") ModuleRegistry.OperationGeneration(5, 0) else generations[it]
        })
        assertFalse(lease.matches(consent) { ModuleRegistry.OperationGeneration(3, 2) })
    }

    @Test fun consentedSourcesAreReviewedTogether() = runBlocking {
        val rows = listOf(signal("a"), signal("b", 9))
        fixture.evidence.promises = { rows.take(1) }
        fixture.evidence.radar = { rows.drop(1) }
        fixture.consent(radar = true)
        val result = requireNotNull(fixture.scan())
        assertEquals(listOf(listOf("Document a"), listOf("Document b")), result.cards.map { it.titles })
        assertTrue(result.limits.isEmpty())
        assertTrue(runtime.current(fixture.registry, result.lease))
    }

    @Test fun onlyTheCurrentTokenAndPurposeCanReadEvidence() = runBlocking {
        val old = fixture.consent()
        val token = fixture.consent()
        assertNull(fixture.scan(old))
        assertNull(fixture.scan(token, background = true))
        assertNull(withContext(SelfCheckBoundary.Session()) { fixture.scan(token) })
        fixture.registry.setEnabled(PredictiveModule.ID, false)
        assertNull(fixture.scan(token))
        assertEquals(0, fixture.evidence.promiseReads)
    }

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

    @Test fun stopOrANewConsentDuringTheReviewPublishesNothing() = runBlocking {
        fixture.consent()
        fixture.evidence.promises = { listOf(signal("a")).fixed() }
        fixture.evidence.duringReview = { fixture.consent() }
        assertTrue(runCatching { fixture.scan() }.exceptionOrNull() is CancellationException)
        fixture.evidence.duringReview = { ScreenPolicy.stopAll() }
        assertTrue(runCatching { fixture.scan() }.exceptionOrNull() is CancellationException)
    }

    @Test fun dismissalHidesThatCardAndLeavesTheOthers() = runBlocking {
        fixture.consent()
        val rows = listOf(signal("a"), signal("b"))
        fixture.evidence.promises = { rows }
        val shown = requireNotNull(fixture.scan())
        val (first, second) = shown.cards
        assertTrue(runtime.feedback(fixture.registry, shown, second.id, Feedback.USEFUL))
        assertEquals(second.id, fixture.scan()?.cards?.first()?.id)
        assertTrue(runtime.feedback(fixture.registry, shown, first.id, Feedback.DISMISS))
        assertEquals(listOf(second.id), fixture.scan()?.cards?.map { it.id })
    }

    @Test fun aStaleUnknownOrUnsavableAnswerIsNotRecorded() = runBlocking {
        fixture.consent()
        var rows = listOf(signal("a"))
        fixture.evidence.promises = { rows }
        val shown = requireNotNull(fixture.scan())
        val id = shown.cards.single().id
        assertFalse(runtime.feedback(fixture.registry, shown, "unknown", Feedback.USEFUL))
        rows = emptyList()
        assertFalse(runtime.feedback(fixture.registry, shown, id, Feedback.DISMISS))
        fixture.consent()
        assertFalse(runtime.feedback(fixture.registry, shown, id, Feedback.DISMISS))
        assertEquals(0.0, fixture.evidence.feedback.weight("predictive-dismiss:$id", ""), 0.0)
    }

    @Test fun anUrgentItemAlertsOnceAndANewOneAlertsAgain() = runBlocking {
        fixture.consent(daily = true)
        val rows = mutableListOf(signal("a"))
        fixture.evidence.promises = { rows.toList() }
        suspend fun daily() = runtime.notify(fixture.registry, requireNotNull(fixture.scan(background = true)))
        daily()
        daily()
        assertEquals(1, fixture.device.log.count { it == "alert" })
        rows += signal("b")
        daily()
        assertEquals(2, fixture.device.log.count { it == "alert" })
    }

    @Test fun noAlertWithoutPermissionDailyConsentOrASavedReservation() = runBlocking {
        val row = signal("a")
        fixture.evidence.promises = { listOf(row) }
        fixture.consent(daily = false)
        runtime.notify(fixture.registry, requireNotNull(fixture.scan()))
        fixture.consent(daily = true)
        val result = requireNotNull(fixture.scan(background = true))
        fixture.device.allowed = false
        runtime.notify(fixture.registry, result)
        fixture.device.allowed = true
        fixture.prefs.writable = false
        runtime.notify(fixture.registry, result)
        assertFalse("alert" in fixture.device.log)
        fixture.prefs.writable = true
        runtime.notify(fixture.registry, result)
        assertTrue("alert" in fixture.device.log)
    }

    /** The same saved row on every read, so only its identity can differ between reads. */
    private fun List<Signal>.fixed() = map { row ->
        row.copy(observedAt = START, evidence = row.evidence.map { it.copy(observedAt = START) })
    }

    private companion object { val START: Instant = Instant.parse("2026-12-01T00:00:00Z") }
}
