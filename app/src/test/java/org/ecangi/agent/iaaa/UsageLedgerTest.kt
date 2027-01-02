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
        assertEquals("Usage count incomplete", org.ecangi.agent.cleanv2.speaking("en") {
            UsageLedger.line(reopened.recordedDay(today)) })
        assertEquals("Comptage d’utilisation incomplet", org.ecangi.agent.cleanv2.speaking("fr") {
            UsageLedger.line(reopened.recordedDay(today)) })
    }

    /** GPT-USAGE-PARTIAL-PERSIST-01: an accepted transport may fail while the durable meter is unavailable. */
    @Test fun failedDispatchAndUnavailableMeterCannotBecomeCompleteWhenStorageReturns() {
        val dir = tmp.newFolder("meter")
        val file = File(dir, "usage.json")
        val held = File(tmp.root, "meter-held")
        val today = LocalDate.now()
        val prior = UsageLedger.Day(2, 30, 4, 6)
        val meter = UsageLedger(file)
        meter.add(today, prior)
        val dispatched = java.util.concurrent.atomic.AtomicInteger()
        val failure = java.io.IOException("synthetic dispatch before headers failed")
        val client = okhttp3.OkHttpClient.Builder().addInterceptor(meter).addInterceptor {
            dispatched.incrementAndGet()
            // Emulate an unavailable storage directory only after the request crosses the transport boundary.
            assertTrue(dir.renameTo(held))
            dir.writeText("synthetic storage obstacle")
            throw failure
        }.build()
        try {
            val thrown = runCatching {
                client.newCall(okhttp3.Request.Builder().url("https://example.invalid").build()).execute().close()
            }.exceptionOrNull()
            assertTrue(thrown === failure)
            assertEquals(1, dispatched.get())
        } finally {
            if (dir.isFile) assertTrue(dir.delete())
            if (held.exists()) assertTrue(held.renameTo(dir))
        }
        // Re-open a fresh object after the unchanged underlying storage becomes accessible.
        val reopened = UsageLedger(file)
        val measured = reopened.measuredDay(today)
        assertEquals("last measured counts must be preserved, no fictitious usage",
            prior.copy(partial = true), measured.day)
        assertFalse("failed durable partial write must never become a complete total", measured.complete)
        val retry = okhttp3.OkHttpClient.Builder().addInterceptor(reopened).addInterceptor { chain ->
            okhttp3.Response.Builder().request(chain.request()).protocol(okhttp3.Protocol.HTTP_1_1)
                .code(200).message("fixture").body("""{"usage":{"prompt_tokens":10,"completion_tokens":2}}""".toResponseBody()).build()
        }.build()
        retry.newCall(okhttp3.Request.Builder().url("https://example.invalid").build()).execute().close()
        val afterRetry = UsageLedger(file).measuredDay(today)
        assertEquals(UsageLedger.Day(3, 40, 4, 8, partial = true), afterRetry.day)
        assertFalse("successful retry cannot settle a different missing attempt", afterRetry.complete)
    }

    @Test fun unavailableLedgerBeforeDispatchRefusesTransportAndPreservesExistingRecord() {
        val dir = tmp.newFolder("initial-meter")
        val held = File(tmp.root, "initial-meter-held")
        val file = File(dir, "usage.json")
        val meter = UsageLedger(file)
        val today = LocalDate.now()
        val prior = UsageLedger.Day(1, 7, 2, 1)
        meter.add(today, prior)
        val calls = java.util.concurrent.atomic.AtomicInteger()
        val client = okhttp3.OkHttpClient.Builder().addInterceptor(meter).addInterceptor {
            calls.incrementAndGet()
            throw AssertionError("must not cross transport")
        }.build()
        assertTrue(dir.renameTo(held))
        dir.writeText("synthetic storage obstacle")
        try {
            val error = runCatching {
                client.newCall(okhttp3.Request.Builder().url("https://example.invalid").build()).execute().close()
            }.exceptionOrNull()
            assertTrue(error is java.io.IOException)
            assertEquals(0, calls.get())
        } finally {
            assertTrue(dir.delete())
            assertTrue(held.renameTo(dir))
        }
        assertEquals(prior, UsageLedger(file).measuredDay(today).day)
        assertTrue(UsageLedger(file).measuredDay(today).complete)
    }

    @Test fun successfulSettlementKeepsOtherDispatchedAttemptUnknownAndBackupPortable() {
        val file = File(tmp.root, "overlap.json")
        val meter = UsageLedger(file)
        val today = LocalDate.now()
        val pending = java.util.concurrent.CountDownLatch(1)
        val release = java.util.concurrent.CountDownLatch(1)
        val pool = java.util.concurrent.Executors.newSingleThreadExecutor()
        fun response(chain: okhttp3.Interceptor.Chain) = okhttp3.Response.Builder().request(chain.request())
            .protocol(okhttp3.Protocol.HTTP_1_1).code(200).message("fixture")
            .body("""{"usage":{"prompt_tokens":10,"completion_tokens":2}}""".toResponseBody()).build()
        val client = okhttp3.OkHttpClient.Builder().addInterceptor(meter).addInterceptor { chain ->
            if (chain.request().url.encodedPath == "/first") {
                pending.countDown()
                check(release.await(10, java.util.concurrent.TimeUnit.SECONDS))
            }
            response(chain)
        }.build()
        val first = pool.submit {
            client.newCall(okhttp3.Request.Builder().url("https://example.invalid/first").build()).execute().close()
        }
        try {
            assertTrue(pending.await(10, java.util.concurrent.TimeUnit.SECONDS))
            assertFalse(UsageLedger(file).measuredDay(today).complete)
            client.newCall(okhttp3.Request.Builder().url("https://example.invalid/second").build()).execute().close()
            val open = UsageLedger(file)
            assertEquals(UsageLedger.Day(1, 10, 0, 2, partial = true), open.measuredDay(today).day)
            assertFalse(open.measuredDay(today).complete)
            val exported = open.exportDays()
            assertFalse(exported.getJSONObject(today.toString()).has("pending"))
            assertFalse(exported.getJSONObject(today.toString()).has("provisional"))
            val portable = org.ecangi.agent.iaaa.deepmemory.BackupExtras.parse(
                JSONObject().put("v", 1).put("usage", exported))!!
            assertTrue(portable.usage.getValue(today).partial)
            val restored = UsageLedger(File(tmp.root, "overlap-restored.json"))
            restored.mergeDays(portable.usage)
            assertFalse(restored.measuredDay(today).complete)
        } finally {
            release.countDown()
            try { first.get(10, java.util.concurrent.TimeUnit.SECONDS) } finally { pool.shutdownNow() }
        }
        assertEquals(UsageLedger.Day(2, 20, 0, 4), UsageLedger(file).measuredDay(today).day)
        assertTrue(UsageLedger(file).measuredDay(today).complete)
    }

    @Test fun confirmedHttpRefusalDoesNotCreateAMeasuredDay() {
        val file = File(tmp.root, "refusal.json")
        val meter = UsageLedger(file)
        val client = okhttp3.OkHttpClient.Builder().addInterceptor(meter).addInterceptor { chain ->
            okhttp3.Response.Builder().request(chain.request()).protocol(okhttp3.Protocol.HTTP_1_1)
                .code(429).message("fixture").body("refused".toResponseBody()).build()
        }.build()
        client.newCall(okhttp3.Request.Builder().url("https://example.invalid").build()).execute().close()
        assertNull(UsageLedger(file).day(LocalDate.now()))
        assertTrue(UsageLedger(file).measuredDay(LocalDate.now()).complete)
        assertFalse(UsageLedger(file).exportDays().has(LocalDate.now().toString()))
    }

    @Test fun balanceAndErrorsAreRead() {
        assertEquals("2.47 USD", UsageLedger.parseBalance("""{"is_available":true,"balance_infos":[{"currency":"USD","total_balance":"2.47"}]}"""))
        assertNull(UsageLedger.parseBalance("{}"))
        assertNull(UsageLedger.parseUsage("""{"error":{"message":"x"}}"""))
    }
}
