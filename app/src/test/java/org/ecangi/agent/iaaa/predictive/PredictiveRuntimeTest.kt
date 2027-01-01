package org.ecangi.agent.iaaa.predictive

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.ecangi.agent.iaaa.modules.ModuleRegistry
import org.ecangi.agent.iaaa.predictive.PredictiveFixture.Companion.signal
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

    @Test fun anItemThatIsBrieflyAbsentDoesNotAlertAgainWhenItReturns() = runBlocking {
        fixture.consent(daily = true)
        val (job, promise, another) = listOf(signal("job"), signal("promise"), signal("another"))
        var rows = listOf(job, promise)
        fixture.evidence.promises = { rows }
        suspend fun alerts(today: List<Signal>): Int {
            rows = today
            runtime.notify(fixture.registry, requireNotNull(fixture.scan(background = true)))
            return fixture.device.log.count { it == "alert" }
        }
        assertEquals(1, alerts(listOf(job, promise)))
        assertEquals(2, alerts(listOf(promise, another)))
        assertEquals(2, alerts(listOf(job, promise, another)))
    }

    @Test fun anItemCompletedAfterTheCheckIsNotAlerted() = runBlocking {
        fixture.consent(daily = true)
        var rows = listOf(signal("a"))
        fixture.evidence.promises = { rows }
        val result = requireNotNull(fixture.scan(background = true))
        rows = emptyList()
        val outcome = runCatching { runtime.notify(fixture.registry, result) }
        assertFalse("alert" in fixture.device.log)
        assertTrue(outcome.exceptionOrNull() is PredictiveEvidenceChanged)
        assertTrue(fixture.prefs.values["notified_fingerprints"] == null)
    }

    @Test fun anItemDismissedAfterTheCheckIsNotAlerted() = runBlocking {
        fixture.consent(daily = true)
        val row = signal("a")
        fixture.evidence.promises = { listOf(row) }
        val result = requireNotNull(fixture.scan(background = true))
        val shown = requireNotNull(fixture.scan())
        assertTrue(runtime.feedback(fixture.registry, shown, shown.cards.single().id, Feedback.DISMISS))
        runCatching { runtime.notify(fixture.registry, result) }
        assertFalse("alert" in fixture.device.log)
    }

    @Test fun aResultOfYesterdayIsNotAlertedToday() = runBlocking {
        fixture.consent(daily = true)
        val row = signal("a")
        fixture.evidence.promises = { listOf(row) }
        val result = requireNotNull(fixture.scan(background = true))
        fixture.now = { Instant.now().plusSeconds(24 * 3600) }
        assertTrue(runCatching { runtime.notify(fixture.registry, result) }
            .exceptionOrNull() is PredictiveEvidenceChanged)
        assertFalse("alert" in fixture.device.log)
    }

    @Test fun stopWhileTheEvidenceIsReadAgainSendsNothing() = runBlocking {
        fixture.consent(daily = true)
        val row = signal("a")
        fixture.evidence.promises = { listOf(row) }
        val result = requireNotNull(fixture.scan(background = true))
        fixture.evidence.promises = { ScreenPolicy.stopAll(); listOf(row) }
        assertTrue(runCatching { runtime.notify(fixture.registry, result) }
            .exceptionOrNull() is CancellationException)
        assertFalse("alert" in fixture.device.log)
    }

    /** The same saved row on every read, so only its identity can differ between reads. */
    private fun List<Signal>.fixed() = map { row ->
        row.copy(observedAt = START, evidence = row.evidence.map { it.copy(observedAt = START) })
    }

    private companion object { val START: Instant = Instant.parse("2026-12-01T00:00:00Z") }

    @Test fun commitmentsTheEngineFollowsAreShownButNotAnnouncedTwice() = runBlocking {
        val duty = signal("a", 0)
        val offer = signal("job").copy(kind = SignalKind.OPPORTUNITY, evidence = listOf(EvidenceKind.VERIFIED_SOURCE,
            EvidenceKind.CONFIRMED_CONTEXT).map { SignalEvidence("ref", "Quote", duty.observedAt, it) })
        fixture.evidence.promises = { listOf(duty) }
        fixture.evidence.followed = true
        fixture.consent(radar = true, daily = true)
        suspend fun daily() = requireNotNull(fixture.scan(background = true)).also {
            runtime.notify(fixture.registry, it)
        }
        assertEquals("still shown in the review", 1, daily().cards.size)
        assertEquals(0, fixture.device.log.count { it == "alert" })
        fixture.evidence.radar = { listOf(offer) }
        daily()
        assertEquals("an opportunity is his to hear about here", 1, fixture.device.log.count { it == "alert" })
        fixture.evidence.radar = { emptyList() }
        fixture.evidence.followed = false
        daily()
        assertEquals("the engine is off: this review speaks again", 2, fixture.device.log.count { it == "alert" })
    }
}
