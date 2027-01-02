package org.ecangi.agent.iaaa.deepmemory

import org.ecangi.agent.iaaa.UsageLedger
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.LocalDate
import java.time.ZoneOffset
import javax.crypto.spec.SecretKeySpec

/** Independent synthetic red witnesses against 40973e83; no external provider or owner data. */
class UsagePeriodWitnessTest {
    @get:Rule val tmp = TemporaryFolder()
    private val date = LocalDate.of(2026, 12, 15)
    private val zone = ZoneOffset.UTC
    private val prior = UsageLedger.Day(2, 30, 4, 6)
    private val key = SecretKeySpec(ByteArray(32) { 46 }, "AES")
    private val oldKey = DeviceKey.override
    private val oldVault = SecureJson.vault
    private val oldAuthority = SecureJson.vaultAuthority

    @After fun restore() {
        DeviceKey.override = oldKey
        SecureJson.vault = oldVault
        SecureJson.vaultAuthority = oldAuthority
    }

    private fun sealedFixture(): Pair<InMemoryVault, UsageLedger> {
        val db = InMemoryVault(tmp.newFolder())
        SecureJson.vault = db
        SecureJson.vaultAuthority = true
        DeviceKey.override = { key }
        val ledger = UsageLedger(File(db.root, "usage.json"))
        ledger.add(date, prior)
        assertEquals(prior, ledger.measuredDay(date, zone).day)
        assertTrue(MemoryCrypto.isSealed(db.load("usage.json")!!.body))
        return db to ledger
    }

    @Test fun aLateDecryptRefusalCannotReportAnExistingDayAsCompleteZero() {
        val (db, ledger) = sealedFixture()
        val body = db.load("usage.json")!!.body.copyOf()
        var reads = 0
        DeviceKey.override = { if (++reads <= 2) key else null }
        val measured = ledger.measuredDay(date, zone)
        val calls = reads
        assertTrue(body.contentEquals(db.load("usage.json")!!.body))
        DeviceKey.override = { key }
        assertEquals(prior, ledger.measuredDay(date, zone).day)
        assertTrue("encrypted key calls=$calls; result=$measured; neither unavailable nor actual prior day",
            !measured.complete || measured.day == prior)
        if (measured.complete) assertTrue("a coherent successful read must not cross the refusal", calls <= 2)
    }

    @Test fun monthReadRefusalAfterValidDayCannotReportCompleteZero() {
        val (db, ledger) = sealedFixture()
        val body = db.load("usage.json")!!.body.copyOf()
        assertTrue(ledger.measuredDay(date, zone).complete)
        DeviceKey.override = { null }
        val month = ledger.month(date)
        assertTrue(body.contentEquals(db.load("usage.json")!!.body))
        DeviceKey.override = { key }
        assertEquals(prior, ledger.month(date))
        assertTrue("unavailable month must not look like measured zero: $month", month.partial)
    }

    @Test fun anActuallyAbsentDayAndMonthRemainComplete() {
        val (_, ledger) = sealedFixture()
        assertEquals(UsageLedger.Measured(null, true), ledger.measuredDay(date.plusDays(1), zone))
        assertEquals(UsageLedger.Day(0, 0, 0, 0), ledger.month(date.plusMonths(1)))
    }

    private fun legacyFixture(markerDay: LocalDate?): Pair<UsageLedger, File?> {
        SecureJson.vault = null
        SecureJson.vaultAuthority = false
        val root = tmp.newFolder()
        val ledger = UsageLedger(File(root, "usage.json"))
        ledger.add(date, prior)
        val marker = markerDay?.let { marker ->
            val stamp = marker.atTime(12, 0).toInstant(zone).toEpochMilli()
            File(root, "usage.json.damaged-$stamp").apply { writeText("synthetic prior record") }
        }
        return ledger to marker
    }

    @Test fun earlierLossInCurrentMonthCannotAppearCompleteAfterValidNewDay() {
        val (ledger, marker) = legacyFixture(date.minusDays(1))
        assertEquals(UsageLedger.Measured(prior, true), ledger.measuredDay(date, zone))
        assertFalse(ledger.measuredDay(date.minusDays(1), zone).complete)
        val month = ledger.month(date)
        assertEquals("synthetic prior record", marker!!.readText())
        assertEquals("available counts are retained, but the month's history is incomplete",
            prior.copy(partial = true), month)
    }

    @Test fun lossBeforeThisMonthOrNoLossMarkerDoesNotPoisonTheCurrentMonth() {
        for (markerDay in listOf(null, date.minusMonths(1))) {
            val (ledger, marker) = legacyFixture(markerDay)
            assertEquals(UsageLedger.Measured(prior, true), ledger.measuredDay(date, zone))
            assertEquals(prior, ledger.month(date))
            if (marker != null) assertEquals("synthetic prior record", marker.readText())
        }
    }
}
