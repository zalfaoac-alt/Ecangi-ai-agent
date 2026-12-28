package org.ecangi.agent.iaaa

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.json.JSONObject
import okhttp3.ResponseBody.Companion.toResponseBody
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

    @Test fun malformedProviderUsageCountsCannotBeCoercedIntoMeasuredTotals() {
        for (json in listOf(
            """{"usage":{"prompt_tokens":"10","completion_tokens":2}}""",
            """{"usage":{"prompt_tokens":10.5,"completion_tokens":2}}""",
            """{"usage":{"prompt_tokens":-10,"completion_tokens":2}}""",
            """{"usage":{"prompt_tokens":10,"completion_tokens":2,"prompt_cache_hit_tokens":11}}""",
            """{"usage":{"completion_tokens":2}}""")) {
            assertNull(json, UsageLedger.parseUsage(json))
        }
        assertEquals(UsageLedger.Day(1, 10, 0, 2),
            UsageLedger.parseUsage("""{"usage":{"prompt_tokens":10,"completion_tokens":2}}"""))
    }

    @Test fun overflowingTokenCountersCannotOverwriteTheLastGoodDay() {
        val ledger = UsageLedger(File(tmp.root, "overflow.json"))
        val day = LocalDate.of(2026, 12, 28)
        val original = UsageLedger.Day(1, Long.MAX_VALUE - 2, 1, 1)
        ledger.add(day, original)
        val attempt = runCatching { ledger.add(day, UsageLedger.Day(1, 9, 0, 1)) }
        assertTrue(attempt.isFailure)
        assertEquals(original, ledger.day(day))
        assertFalse(UsageLedger.line(original).contains("-"))
    }

    @Test fun aMalformedSuccessfulWireResponseCannotBeReportedAsMeasuredZero() {
        val ledger = UsageLedger(File(tmp.root, "partial.json"))
        val client = okhttp3.OkHttpClient.Builder().addInterceptor(ledger).addInterceptor { chain ->
            okhttp3.Response.Builder().request(chain.request()).protocol(okhttp3.Protocol.HTTP_1_1)
                .code(200).message("fixture").body("""{"choices":[{"message":{"content":"fixture"}}],"usage":{"prompt_tokens":"bad"}}""".toResponseBody()).build()
        }.build()
        client.newCall(okhttp3.Request.Builder().url("https://example.org").build()).execute().close()
        val today = LocalDate.now()
        assertFalse(ledger.measuredDay(today).complete)
        assertNull(ledger.day(today))
        assertTrue(ledger.recordedDay(today)!!.partial)
        val parsed = org.ecangi.agent.iaaa.deepmemory.BackupExtras.parse(
            JSONObject().put("v", 1).put("usage", ledger.exportDays()))!!
        assertTrue(parsed.usage.getValue(today).partial)
        val reopened = UsageLedger(File(tmp.root, "restored-usage.json"))
        reopened.mergeDays(parsed.usage)
        assertFalse(reopened.measuredDay(today).complete)
        assertTrue(reopened.recordedDay(today)!!.partial)
        assertEquals("Usage count incomplete", org.ecangi.agent.cleanv2.speaking("en") { UsageLedger.line(reopened.recordedDay(today)) })
        assertEquals("Comptage d’utilisation incomplet", org.ecangi.agent.cleanv2.speaking("fr") { UsageLedger.line(reopened.recordedDay(today)) })
    }

    @Test fun balanceAndErrorsAreRead() {
        assertEquals("2.47 USD", UsageLedger.parseBalance("""{"is_available":true,"balance_infos":[{"currency":"USD","total_balance":"2.47"}]}"""))
        assertNull(UsageLedger.parseBalance("{}"))
        assertNull(UsageLedger.parseUsage("""{"error":{"message":"x"}}"""))
    }
}
