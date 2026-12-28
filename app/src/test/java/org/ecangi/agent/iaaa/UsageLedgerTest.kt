package org.ecangi.agent.iaaa

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.LocalDate

class UsageLedgerTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun repliesAreAddedUpPerDayAndMonth() {
        val ledger = UsageLedger(File(tmp.root, "usage.json"))
        val d = UsageLedger.parseUsage("""{"usage":{"prompt_tokens":1000,"prompt_cache_hit_tokens":800,"completion_tokens":200}}""")!!
        ledger.add(LocalDate.of(2026, 11, 27), d); ledger.add(LocalDate.of(2026, 11, 27), d);
            ledger.add(LocalDate.of(2026, 11, 2), d)
        assertEquals(UsageLedger.Day(2, 2000, 1600, 400), ledger.day(LocalDate.of(2026, 11, 27)))
        assertEquals(3L, ledger.month(LocalDate.of(2026, 11, 27)).calls)
        assertEquals("2 requests · 2k tokens (80% cached)",
            org.ecangi.agent.cleanv2.speaking("en") { UsageLedger.line(ledger.day(LocalDate.of(2026, 11, 27))) })
    }

    @Test fun anUnreadableLedgerThatCannotBePreservedMustNotBeOverwritten() {
        val file = File(tmp.root, "usage.json").apply { writeText("synthetic damaged ledger") }
        val ledger = UsageLedger(file) { _, _ -> false }
        val attempt = runCatching { ledger.add(LocalDate.of(2026, 12, 28), UsageLedger.Day(1, 3, 0, 1)) }
        assertTrue(attempt.isFailure)
        assertEquals("synthetic damaged ledger", file.readText())
        assertTrue(runCatching { ledger.exportDays() }.isFailure)
        assertEquals("synthetic damaged ledger", file.readText())
    }

    @Test fun balanceAndErrorsAreRead() {
        assertEquals("2.47 USD", UsageLedger.parseBalance("""{"is_available":true,"balance_infos":[{"currency":"USD","total_balance":"2.47"}]}"""))
        assertNull(UsageLedger.parseBalance("{}"))
        assertNull(UsageLedger.parseUsage("""{"error":{"message":"x"}}"""))
    }
}
