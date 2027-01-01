package org.ecangi.agent.iaaa

import java.time.LocalDate
import java.time.ZoneOffset
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UsageLedgerCodecTest {
    private val day = LocalDate.of(2026, 12, 30)
    private val measured = UsageLedger.Day(1, 10, 2, 3)
    private val pending = UsageLedgerCodec.Entry(measured, setOf("fixture-attempt"))

    @Test fun aPendingIdentityRoundTripsButItsMeasuredViewRemainsPartial() {
        val encoded = UsageLedgerCodec.row(pending)
        assertEquals(pending, UsageLedgerCodec.entry(encoded))
        assertEquals(measured.copy(partial = true), UsageLedgerCodec.numbers(encoded))
        assertNull(UsageLedgerCodec.entry(encoded.put("pending", org.json.JSONArray(listOf("same", "same")))))
    }

    @Test fun recoveredSnapshotNeverClaimsCompleteDailyOrMonthlyCounts() {
        val data = JSONObject().put(day.toString(), UsageLedgerCodec.row(measured))
        val current = UsageLedgerCodec.MeasurementSnapshot(data)
        val older = current.copy(previous = true)
        assertTrue(UsageLedgerCodec.measure(current, day, ZoneOffset.UTC) { false }.complete)
        assertFalse(UsageLedgerCodec.measure(older, day, ZoneOffset.UTC) { false }.complete)
        assertEquals(measured, UsageLedgerCodec.monthFrom(current, day, ZoneOffset.UTC) { false })
        assertEquals(measured.copy(partial = true), UsageLedgerCodec.monthFrom(older, day, ZoneOffset.UTC) { false })
    }
}
