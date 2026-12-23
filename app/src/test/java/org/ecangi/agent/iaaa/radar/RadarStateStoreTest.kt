package org.ecangi.agent.iaaa.radar

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class RadarStateStoreTest {
    private fun store(): RadarStateStore = RadarStateStore(MemoryPersistence())
    private class MemoryPersistence : RadarPersistence {
        var state = RadarState()
        override fun read() = state
        override fun write(next: RadarState) { state = next }
    }
    private val config = RadarConfig("Lebanon", "registered", recurring = true, notifications = true, approved = true)
    private fun result() = RadarScan(ScanState.COMPLETE, listOf(radarRecord()), listOf(radarRecord()), emptyMap(), 1)

    @Test fun staleScanCannotCommitAfterStopAndReenable() {
        val store = store()
        val first = store.configure(config)
        store.disable()
        val second = store.configure(config)
        assertNotEquals(first.generation, second.generation)
        assertNull(store.commit(first.generation, result(), RADAR_NOW, true))
        assertTrue(store.snapshot().records.isEmpty())
        assertNotNull(store.commit(second.generation, result(), RADAR_NOW, true))
    }

    @Test fun commitPersistsAlertReservationBeforeNotificationAndDoesNotReviveItOnNextScan() {
        val store = store()
        val state = store.configure(config)
        val written = requireNotNull(store.commit(state.generation, result(), RADAR_NOW, true))
        assertEquals(AlertDelivery.RESERVED, written.delivery)
        assertEquals(1, written.alertCount)
        assertFalse(store.finishDelivery(state.generation + 1, written.scanSerial, AlertDelivery.POSTED))
        assertEquals(AlertDelivery.RESERVED, store.snapshot().delivery)
        val next = requireNotNull(store.commit(state.generation, result().copy(newAlerts = emptyList()),
            RADAR_NOW.plusSeconds(5), true))
        assertEquals(AlertDelivery.UNKNOWN, next.delivery)
        assertFalse(store.finishDelivery(state.generation, written.scanSerial, AlertDelivery.POSTED))
    }

    @Test fun stopKeepsExistingRecordsAndDisablesRecurringAndNotificationConsent() {
        val store = store()
        val state = store.configure(config)
        store.commit(state.generation, result(), RADAR_NOW, true)
        val stopped = store.disable()
        assertEquals(1, stopped.records.size)
        assertFalse(requireNotNull(stopped.config).recurring)
        assertFalse(requireNotNull(stopped.config).notifications)
        assertNull(store.commit(state.generation, result(), RADAR_NOW, true))
    }

    @Test fun codecRoundTripPreservesDecisionEvidenceAndDeviceBoundConsent() {
        val saved = RadarState(generation = 7, config = config,
            records = listOf(radarRecord().copy(decision = OwnerDecision.REJECTED)),
            lastScanAt = RADAR_NOW, lastScanState = ScanState.DEGRADED, scanSerial = 8,
            delivery = AlertDelivery.BLOCKED, alertCount = 2)
        assertEquals(saved, RadarStateCodec.decode(RadarStateCodec.encode(saved)))
        assertThrows(Exception::class.java) { RadarStateCodec.decode("{\"version\":1,\"records\":[{}]}") }
    }

    @Test fun concurrentOwnerImportSurvivesScanCommitAndRescanCannotReserveDuplicate() {
        val store = store()
        val configured = store.configure(config)
        val lead = radarRecord().copy(notice = radarNotice().copy(officialId = "manual-lead",
            origin = NoticeOrigin.LEAD, category = NoticeCategory.STRATEGIC_TARGET),
            verification = Verification.UNVERIFIED, evidence = emptySet(), lastVerified = null)
        assertNotNull(store.importLead(configured.generation, lead))
        val first = requireNotNull(store.commit(configured.generation, result(), RADAR_NOW, true))
        assertEquals(2, first.records.size)
        assertEquals(AlertDelivery.RESERVED, first.delivery)
        assertTrue(store.finishDelivery(first.generation, first.scanSerial, AlertDelivery.POSTED))
        val again = requireNotNull(store.commit(configured.generation, result(), RADAR_NOW.plusSeconds(5), true))
        assertEquals(2, again.records.size)
        assertEquals(AlertDelivery.POSTED, again.delivery)
        assertEquals(1, again.alertCount)
    }

    @Test fun anotherCountryForgetsTheScanButKeepsNoticesAndDecisions() {
        val store = store()
        val failed = result().copy(state = ScanState.DEGRADED, sourcesWithMore = setOf("source"),
            unavailable = mapOf("source" to SourceFailure.ACCESS_FAILED))
        store.commit(store.configure(config).generation, failed, RADAR_NOW, false)
        store.decide(radarNotice(), OwnerDecision.REJECTED)
        val same = store.configure(config.copy(country = " LEBANON", recurring = false))
        assertEquals(RADAR_NOW, same.lastScanAt)
        assertEquals(ScanState.DEGRADED, same.lastScanState)
        val other = store.configure(config.copy(country = "France"))
        assertNull(other.lastScanAt)
        assertNull(other.lastScanState)
        assertTrue(other.unavailable.isEmpty() && other.sourcesWithMore.isEmpty())
        assertEquals(OwnerDecision.REJECTED, other.records.single().decision)
    }

    @Test fun everySavedChangeGivesAnotherRevisionEvenWhenItsWriteFailed() {
        val store = store()
        var last = RadarStateStore.revision.get()
        fun changed() = (RadarStateStore.revision.get() != last).also { last = RadarStateStore.revision.get() }
        val state = store.configure(config)
        assertTrue(changed())
        store.snapshot()
        assertFalse(changed())
        store.commit(state.generation, result(), RADAR_NOW, false)
        assertTrue(changed())
        store.disable()
        assertTrue(changed())
        val failing = RadarStateStore(object : RadarPersistence {
            override fun read() = RadarState()
            override fun write(next: RadarState) { error("storage unavailable") }
        })
        assertThrows(IllegalStateException::class.java) { failing.configure(config) }
        assertTrue(changed())
    }

    @Test fun failedStateWriteDoesNotReportSuccess() {
        val store = RadarStateStore(object : RadarPersistence {
            override fun read() = RadarState(config = config)
            override fun write(next: RadarState) { error("storage unavailable") }
        })
        assertThrows(IllegalStateException::class.java) { store.commit(0, result(), RADAR_NOW, true) }
    }

    @Test fun blockedReservationSurvivesReopenAndUnknownReceiptIsNeverRetried() {
        val persistence = MemoryPersistence()
        val firstStore = RadarStateStore(persistence)
        val configured = firstStore.configure(config)
        val first = requireNotNull(firstStore.commit(configured.generation, result(), RADAR_NOW, true))
        persistence.state = RadarStateCodec.decode(RadarStateCodec.encode(persistence.state))
        val reopened = RadarStateStore(persistence)
        assertTrue(reopened.finishDelivery(first.generation, first.scanSerial, AlertDelivery.BLOCKED))
        assertFalse(reopened.snapshot().records.single().notified)
        val second = requireNotNull(reopened.commit(configured.generation, result(), RADAR_NOW.plusSeconds(1), true))
        assertEquals(AlertDelivery.RESERVED, second.delivery)
        assertTrue(reopened.finishDelivery(second.generation, second.scanSerial, AlertDelivery.UNKNOWN))
        persistence.state = RadarStateCodec.decode(RadarStateCodec.encode(persistence.state))
        val afterUnknown = RadarStateStore(persistence)
        val third = requireNotNull(afterUnknown.commit(configured.generation, result(), RADAR_NOW.plusSeconds(2), true))
        assertEquals(AlertDelivery.UNKNOWN, third.delivery)
        assertTrue(third.records.single().notified)
    }
}
