package org.ecangi.agent.iaaa.predictive

import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.predictive.PredictiveFixture.Companion.signal
import org.ecangi.agent.iaaa.radar.AcquisitionResult
import org.ecangi.agent.iaaa.radar.ConfirmedFact
import org.ecangi.agent.iaaa.radar.ConfirmedProfile
import org.ecangi.agent.iaaa.radar.OpportunityRadar
import org.ecangi.agent.iaaa.radar.OpportunitySourceRegistry
import org.ecangi.agent.iaaa.radar.OwnerDecision
import org.ecangi.agent.iaaa.radar.RadarConfig
import org.ecangi.agent.iaaa.radar.RadarModule
import org.ecangi.agent.iaaa.radar.RadarPersistence
import org.ecangi.agent.iaaa.radar.RadarScanRequest
import org.ecangi.agent.iaaa.radar.RadarSources
import org.ecangi.agent.iaaa.radar.RadarState
import org.ecangi.agent.iaaa.radar.RadarStateStore
import org.ecangi.agent.iaaa.radar.ReliefWebAdapter
import org.ecangi.agent.iaaa.radar.ScanState
import org.ecangi.agent.iaaa.radar.SourceFailure
import org.ecangi.agent.iaaa.screen.ScreenPolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.time.Instant
import java.time.ZoneId

/** The real adapter, scan core, radar store, projection and runtime together; only network and disk are fake. */
class PredictiveRadarPipelineTest {
    @get:Rule val dir = TemporaryFolder()
    private val fixture by lazy { PredictiveFixture(dir.root) }
    private val zone = ZoneId.of("Asia/Beirut")
    private var now = Instant.parse("2026-12-22T12:00:00Z")
    private val config = RadarConfig("Lebanon", "test", recurring = false, notifications = false, approved = true)
    private val profile = ConfirmedProfile("rev", listOf(ConfirmedFact("1", "Supply chain coordinator", "memory:1")))
    private val store = RadarStateStore(object : RadarPersistence {
        private var saved = RadarState()
        override fun read() = saved
        override fun write(next: RadarState) { saved = next }
    })

    private var afterRead: () -> Unit = {}

    @Before fun connect() {
        store.configure(config)
        fixture.now = { now }
        fixture.evidence.radarRead = {
            val read = PredictiveSources.radarRead(store.snapshot(), profile, "deepseek", now, zone)
            // The barrier: the evidence is already read, the alert is not yet reserved.
            afterRead.also { afterRead = {} }()
            read
        }
        fixture.consent(promises = false, radar = true, daily = true)
    }

    @After fun resume() = ScreenPolicy.resume(byOwner = true)

    private fun row(id: Any = 1, host: String = "reliefweb.int", status: String = "published") = """{"id":"$id","fields":{"title":"Supply chain coordinator",
        "url":"https://$host/job/$id","status":"$status","type":[{"name":"Job"}],
        "country":[{"name":"Lebanon"}],"date":{"created":"2026-12-20T00:00:00+00:00",
        "closing":"2026-12-24T10:00:00+00:00"}}}"""

    private fun page(vararg rows: String, total: Int = rows.size) = ReliefWebAdapter.parse(
        """{"count":${rows.size},"totalCount":$total,"data":[${rows.joinToString(",")}]}""", now)

    /** One radar scan exactly as production commits it. */
    private fun radarScan(budget: Int = 1, active: () -> Boolean = { true }, answer: () -> AcquisitionResult) {
        val before = store.snapshot()
        val radar = OpportunityRadar(OpportunitySourceRegistry(RadarSources.policies(true)))
        val scan = radar.scan(RadarScanRequest(listOf(ReliefWebAdapter.ID), before.records, budget, now), active) {
            answer()
        }
        store.commit(before.generation, scan, now, notify = false)
    }

    private fun review() = runBlocking { requireNotNull(fixture.scan(background = true)) }
    private fun saysNothingToReview(result: PredictiveResult) =
        PredictiveContent.summary(result).any { it.text == org.ecangi.agent.R.string.predictive_empty }

    private fun assertUnavailable(reason: String) {
        val result = review()
        assertEquals(reason, setOf(PredictiveLimit.RADAR_UNAVAILABLE), result.limits)
        assertTrue(reason, result.cards.isEmpty())
        assertFalse(reason, saysNothingToReview(result))
    }

    @Test fun onlyASuccessfulScanMayShowACardOrClaimThereIsNothing() {
        assertUnavailable("no scan has ever run")
        radarScan { page(row()) }
        assertEquals(ScanState.COMPLETE, store.snapshot().lastScanState)
        assertEquals(1, review().cards.size)
        now = now.plusSeconds(3600)
        radarScan { page() }
        // The successful empty answer no longer confirms the saved notice.
        assertTrue(saysNothingToReview(review()))
    }

    @Test fun everyUnsuccessfulScanIsUnavailableEvenWhileRecentEvidenceIsStored() {
        val failures = mapOf<String, () -> AcquisitionResult>(
            "network" to { AcquisitionResult.Unavailable(SourceFailure.ACCESS_FAILED) },
            "authorization" to { AcquisitionResult.Unavailable(SourceFailure.NOT_AUTHORIZED) },
            "exception" to { error("socket closed") },
            "unreadable answer" to { ReliefWebAdapter.parse("<html>", now) },
            "only links outside the official site" to { page(row(id = 2, host = "example.org")) },
            "a published notice without an official number" to { page(row(id = "job-2")) },
            "damaged row" to { page(row(), """{"id":"2"}""") })
        failures.forEach { (reason, answer) ->
            now = now.plusSeconds(60)
            radarScan { page(row()) }
            assertEquals(reason, 1, review().cards.size)
            now = now.plusSeconds(60)
            radarScan { answer() }
            assertEquals(reason, 1, store.snapshot().records.count { it.notice.officialId == "1" })
            assertUnavailable(reason)
        }
    }

    @Test fun aNoticeThePublisherWithdrewIsASuccessfulAnswer() {
        radarScan { page(row(status = "expired")) }
        assertEquals(ScanState.COMPLETE, store.snapshot().lastScanState)
        assertTrue(saysNothingToReview(review()))
    }

    @Test fun aCancelledScanChangesNothingAndNeverRenewsTheOldEvidence() {
        radarScan { page(row()) }
        val scannedAt = now
        now = now.plusSeconds(24 * 3600)
        radarScan(active = { false }) { page(row()) }
        val shown = review().cards.single()
        assertEquals(scannedAt, shown.evidence.first().observedAt)
        now = scannedAt.plusSeconds(48 * 3600 + 1)
        assertUnavailable("the last successful scan is older than 48 hours")
    }

    @Test fun anIncompleteScanIsStatedAndNeverClaimsThereIsNothing() {
        radarScan { page(row(), total = 500) }
        assertEquals(setOf(PredictiveLimit.RADAR_PARTIAL), review().limits)
        assertEquals(1, review().cards.size)
        now = now.plusSeconds(60)
        radarScan(budget = 0) { error("not reached") }
        val skipped = review()
        assertTrue(skipped.cards.isEmpty())
        assertEquals(setOf(PredictiveLimit.RADAR_PARTIAL), skipped.limits)
        assertFalse(saysNothingToReview(skipped))
    }

    @Test fun evidenceOfTheFormerCountryIsNotAReviewOfTheNewOne() {
        radarScan { page(row()) }
        val before = review()
        store.configure(config.copy(country = "France"))
        assertUnavailable("no scan of the new country has finished")
        runCatching { fixture.runtime.notify(fixture.registry, before) }
        assertFalse("alert" in fixture.device.log)
        radarScan(active = { false }) { page(row()) }
        assertUnavailable("the first scan of the new country was cancelled")
        now = now.plusSeconds(60)
        radarScan { page() }
        assertTrue(saysNothingToReview(review()))
    }

    @Test fun settingsThatDoNotChangeTheSearchKeepItsEvidence() {
        radarScan { page(row()) }
        store.configure(config.copy(country = " lebanon ", recurring = true, notifications = true))
        assertEquals(1, review().cards.size)
        store.disable()
        assertUnavailable("radar is no longer approved")
        store.configure(config)
        assertEquals(1, review().cards.size)
    }

    @Test fun aSavedScanWithoutASuccessfulOutcomeIsUnavailable() {
        radarScan { page(row()) }
        val good = store.snapshot()
        fun read(state: RadarState) = PredictiveSources.radarRead(state, profile, "deepseek", now, zone)
        assertEquals(1, read(good)?.signals?.size)
        assertNull(read(good.copy(lastScanState = null)))
        assertNull(read(good.copy(lastScanState = ScanState.STOPPED)))
        assertNull("degraded without a stated reason", read(good.copy(lastScanState = ScanState.DEGRADED)))
    }

    @Test fun aScanThatFailsAfterTheReviewStopsItsAlertAndRecoveryAlertsOnlyOnce() {
        radarScan { page(row()) }
        val first = review()
        now = now.plusSeconds(60)
        radarScan { AcquisitionResult.Unavailable(SourceFailure.ACCESS_FAILED) }
        val stale = runCatching { fixture.runtime.notify(fixture.registry, first) }
        assertTrue(stale.exceptionOrNull() is PredictiveEvidenceChanged)
        assertFalse("alert" in fixture.device.log)
        repeat(3) {
            now = now.plusSeconds(60)
            radarScan { page(row()) }
            fixture.runtime.notify(fixture.registry, review())
            now = now.plusSeconds(60)
            radarScan { AcquisitionResult.Unavailable(SourceFailure.ACCESS_FAILED) }
            fixture.runtime.notify(fixture.registry, review())
        }
        assertEquals(1, fixture.device.log.count { it == "alert" })
    }

    @Test fun switchingRadarOrTheReviewOffAfterTheReviewStopsItsAlert() {
        radarScan { page(row()) }
        listOf(RadarModule.ID, PredictiveModule.ID).forEach { module ->
            fixture.consent(promises = false, radar = true, daily = true)
            val result = review()
            fixture.registry.setEnabled(module, false)
            fixture.registry.setEnabled(module, true, confirmed = true)
            fixture.runtime.notify(fixture.registry, result)
            assertFalse(module, "alert" in fixture.device.log)
        }
    }

    @Test fun theDayOfAnAlertIsTheDayInBeirut() {
        fixture.consent(promises = true, daily = true)
        val seen = Instant.parse("2026-12-01T00:00:00Z")
        val row = signal("a").let { signal ->
            signal.copy(due = java.time.LocalDate.parse("2026-12-24"), observedAt = seen,
                evidence = signal.evidence.map { it.copy(observedAt = seen) })
        }
        fixture.evidence.promises = { listOf(row) }
        now = Instant.parse("2026-12-22T21:59:30Z")
        val evening = review()
        now = Instant.parse("2026-12-22T22:00:30Z")
        assertTrue("midnight in Beirut", runCatching { fixture.runtime.notify(fixture.registry, evening) }
            .exceptionOrNull() is PredictiveEvidenceChanged)
        now = Instant.parse("2026-12-22T23:59:30Z")
        val night = review()
        now = Instant.parse("2026-12-23T00:00:30Z")
        fixture.runtime.notify(fixture.registry, night)
        assertEquals("midnight in UTC changes nothing", 1, fixture.device.log.count { it == "alert" })
    }

    @Test fun anotherCountryScannedAtTheSameInstantDoesNotRevivePreviousNotices() {
        radarScan { page(row()) }
        assertEquals(1, review().cards.size)
        store.decide(store.snapshot().records.single().notice, OwnerDecision.SAVED)
        store.configure(config.copy(country = "France"))
        radarScan { page() }
        val kept = store.snapshot()
        assertEquals(kept.lastScanAt, kept.records.single().lastVerified)
        assertEquals(OwnerDecision.SAVED, kept.records.single().decision)
        val result = review()
        assertTrue(result.cards.isEmpty())
        assertTrue(saysNothingToReview(result))
    }

    @Test fun aNoticeMissingFromASecondScanAtTheSameInstantIsNoLongerCurrent() {
        radarScan { page(row(1), row(2)) }
        assertEquals(2, titles(review()))
        radarScan { page(row(2)) }
        assertEquals(1, titles(review()))
        radarScan { page(row(1)) }
        assertEquals(1, titles(review()))
    }

    @Test fun afterTheClockGoesBackOnlyTheLatestScanIsCurrent() {
        radarScan { page(row(1), row(2)) }
        now = now.minusSeconds(3600)
        assertUnavailable("the saved scan is in the future")
        repeat(3) {
            radarScan { page(row(1)) }
            assertEquals("a confirmed notice stays visible", 1, titles(review()))
            assertEquals("no receipt is kept twice", 1,
                store.snapshot().records.first { it.notice.officialId == "1" }.evidence.size)
        }
        radarScan { page() }
        assertTrue(saysNothingToReview(review()))
        now = now.plusSeconds(3600)
        assertTrue("the first instant returns", review().cards.isEmpty())
    }

    private fun titles(result: PredictiveResult) = result.batch.alertIds.size

    /** Changes something exactly between the last evidence read and the alert; nothing may be sent or reserved. */
    private fun assertNoAlertWhen(reason: String, change: () -> Unit) {
        val result = review()
        assertEquals(reason, 1, result.batch.alertIds.size)
        afterRead = change
        assertTrue(reason, runCatching { fixture.runtime.notify(fixture.registry, result) }.isFailure)
        assertFalse(reason, "alert" in fixture.device.log)
        assertNull(reason, fixture.prefs.values["notified_fingerprints"])
    }

    @Test fun radarChangesBetweenTheLastReadAndTheAlertSendAndReserveNothing() {
        radarScan { page(row()) }
        assertNoAlertWhen("new completed scan") { radarScan { page() } }
        radarScan { page(row()) }
        assertNoAlertWhen("radar authorization withdrawn") { store.disable() }
        store.configure(config)
        assertNoAlertWhen("country changed") { store.configure(config.copy(country = "France")) }
        // The refused alert reserved nothing, so the same notice still alerts once it is true again.
        radarScan { page(row()) }
        repeat(2) { fixture.runtime.notify(fixture.registry, review()) }
        assertEquals(1, fixture.device.log.count { it == "alert" })
    }

    @Test fun stopAndModuleOffBetweenTheLastReadAndTheAlertSendAndReserveNothing() {
        radarScan { page(row()) }
        assertNoAlertWhen("radar module off") { fixture.registry.setEnabled(RadarModule.ID, false) }
        fixture.registry.setEnabled(RadarModule.ID, true, confirmed = true)
        assertNoAlertWhen("review module off") { fixture.registry.setEnabled(PredictiveModule.ID, false) }
        fixture.registry.setEnabled(PredictiveModule.ID, true, confirmed = true)
        fixture.consent(promises = false, radar = true, daily = true)
        assertNoAlertWhen("stop") { ScreenPolicy.stopAll() }
    }

    @Test fun aStopAfterTheSourcesWereComparedStillSendsAndReservesNothing() {
        radarScan { page(row()) }
        val result = review()
        var comparisons = 0
        fixture.evidence.whenCompared = { if (++comparisons == 2) ScreenPolicy.stopAll() }
        fixture.runtime.notify(fixture.registry, result)
        assertEquals(2, comparisons)
        assertFalse("alert" in fixture.device.log)
        assertNull(fixture.prefs.values["notified_fingerprints"])
    }

    /** The app changes radar only while holding ScreenPolicy, so a change cannot enter between check and alert. */
    @Test fun aRadarChangeWaitsUntilAnAdmittedAlertIsReserved() {
        radarScan { page(row()) }
        val result = review()
        val other = Thread { synchronized(ScreenPolicy) { store.configure(config.copy(country = "France")) } }
        fixture.device.whenAsked = {
            other.start()
            while (other.state != Thread.State.BLOCKED) {
                assertTrue("the change did not wait", other.isAlive)
                Thread.onSpinWait()
            }
            assertEquals("Lebanon", store.snapshot().config?.country)
        }
        fixture.runtime.notify(fixture.registry, result)
        other.join()
        assertEquals(1, fixture.device.log.count { it == "alert" })
        assertEquals("France", store.snapshot().config?.country)
    }

    @Test fun aCommitmentCompletedBetweenTheLastReadAndTheAlertSendsAndReservesNothing() {
        fixture.consent(promises = true, daily = true)
        val row = signal("a")
        now = Instant.now()
        fixture.evidence.promises = { listOf(row) }
        val result = review()
        assertEquals(1, result.batch.alertIds.size)
        fixture.evidence.promises = { listOf(row).also { fixture.evidence.changes++ } }
        assertTrue(runCatching { fixture.runtime.notify(fixture.registry, result) }
            .exceptionOrNull() is PredictiveEvidenceChanged)
        assertFalse("alert" in fixture.device.log)
        assertNull(fixture.prefs.values["notified_fingerprints"])
    }
}
