package org.ecangi.agent.iaaa

import org.ecangi.agent.iaaa.diag.Resources
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.LocalDate
import java.time.ZoneOffset

/** ChatGPT R7.1: a real malformed ledger file is reported as unavailable, never as a measured zero; recovery still
 * works. */
class UsageLedgerReadTest {
    @get:Rule val tmp = TemporaryFolder()
    private val today = LocalDate.now(ZoneOffset.UTC)

    @Test fun aMalformedLedgerIsNotAMeasuredZero() {
        val f = File(tmp.root, "usage.json").apply { writeText("{\"${today}\": {\"calls\": 3,") }   // truncated write
        val ledger = UsageLedger(f)
        val m = ledger.measuredDay(today, ZoneOffset.UTC)
        assertFalse(m.complete)
        // set aside, not overwritten
        assertTrue(tmp.root.listFiles()!!.any { it.name.startsWith("usage.json.damaged-") })
        val again = ledger.measuredDay(today, ZoneOffset.UTC)
        // today's count stays partial
        assertFalse(again.complete); assertTrue(again.reason.contains("reset today"))
        val v = Resources.usage { ledger.measuredDay(today, ZoneOffset.UTC).let {
            if (!it.complete) throw IllegalStateException(it.reason) else it.day } }
        assertTrue(v.all { it.value == null && it.basis == Resources.Basis.UNAVAILABLE })
    }

    @Test fun aReadableLedgerIsMeasured_includingARealZero() {
        val f = File(tmp.root, "usage.json")
        // no file yet: nothing used
        assertTrue(UsageLedger(f).measuredDay(today, ZoneOffset.UTC).complete)
        UsageLedger(f).add(today, UsageLedger.Day(2, 10, 0, 5))
        val m = UsageLedger(f).measuredDay(today, ZoneOffset.UTC)
        assertTrue(m.complete); assertEquals(2L, m.day!!.calls)
    }

    @Test fun theHealthReportShowsTheCachedShareOfInput() {
        val f = File(tmp.root, "usage.json")
        UsageLedger(f).add(today, UsageLedger.Day(3, 9000, 6000, 300))
        val v = Resources.usage { UsageLedger(f).day(today) }
        assertEquals(6000L, v.single { it.name == "cached input tokens today" }.value)
        assertEquals(9000L, v.single { it.name == "input tokens today" }.value)
    }
}
