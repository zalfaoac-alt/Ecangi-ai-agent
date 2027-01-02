package org.ecangi.agent.iaaa

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.LocalDate
import java.time.ZoneOffset

class UsageUncountedTest {
    @get:Rule val tmp = TemporaryFolder()
    private val day = LocalDate.parse("2026-12-15")
    private fun at(d: LocalDate, hour: Int) = d.atTime(hour, 0).toInstant(ZoneOffset.UTC).toEpochMilli()

    @Test fun oneMarkForEachDayAndOnlyThatPeriodIsIncomplete() {
        val file = File(tmp.root, "usage.json")
        val ledger = UsageLedger(file)
        val count = UsageLedger.Day(1, 10, 4, 5)
        ledger.add(day, count); ledger.add(day.plusDays(1), count)
        UsageUncounted.mark(file, at(day, 1), ZoneOffset.UTC)
        UsageUncounted.mark(file, at(day, 23), ZoneOffset.UTC)
        val marks = tmp.root.listFiles().orEmpty().mapNotNull { UsageUncounted.time(file, it) }
        assertEquals(listOf(at(day, 1)), marks)
        assertFalse(ledger.measuredDay(day, ZoneOffset.UTC).complete)
        assertEquals(count, ledger.measuredDay(day, ZoneOffset.UTC).day)
        assertTrue("the next day is whole", ledger.measuredDay(day.plusDays(1), ZoneOffset.UTC).complete)
    }

    @Test fun anotherFileIsNeverAMark() {
        val file = File(tmp.root, "usage.json")
        assertNull(UsageUncounted.time(file, File(tmp.root, "usage.json.damaged-5")))
        assertNull(UsageUncounted.time(file, File(tmp.root, "usage.json.uncounted-x")))
        assertTrue(runCatching { UsageUncounted.mark(File(File(tmp.root, "f").apply { writeText("x") }, "usage.json")) }
            .isFailure)
    }
}
