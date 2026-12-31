package org.ecangi.agent.iaaa.spend

import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.ecangi.agent.iaaa.deepmemory.FakePreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.UnknownHostException
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

/** Independent integer ledger model across real admission, synthetic transport, settlement, and reopened preferences.
 * Rates deliberately use the existing pinned table, not a current provider invoice. No real network. */
class BudgetConservationWitnessTest {
    private class Fixture {
        val prefs = FakePreferences()
        fun store() = SpendMeter.Store(prefs, ZoneOffset.UTC)
        var time = Instant.parse("2026-12-12T12:00:00Z")
        var wire = 0
        var kind = "known"
        var output = 100L
        val meter = SpendInterceptor({store().statusAt("deepseek",time)},
            {at, m -> store().record("deepseek",at,m)}, {"synthetic cap"}, {time},
            unknown = {at, bound -> store().record("deepseek",at,null,bound)},
            admission = SpendInterceptor.Admission({at -> store().statusAt("deepseek",at)}))
        val client = OkHttpClient.Builder().addInterceptor(meter).addInterceptor { c ->
            wire++
            if (kind == "dns") throw UnknownHostException("fixture no dispatch")
            if (kind == "timeout") throw java.net.SocketTimeoutException("synthetic lost reply")
            val response = when(kind) {
                "unknown" -> """{"choices":[{"message":{"content":"fixture"}}]}"""
                "bad-usage" ->
                    """{"model":"deepseek-flash","usage":{"prompt_tokens":0,
                        "prompt_cache_hit_tokens":0,"completion_tokens":-1}}"""
                else ->
                    """{"model":"deepseek-flash","usage":{"prompt_tokens":0,
                        "prompt_cache_hit_tokens":0,"completion_tokens":$output}}"""
            }
            Response.Builder().request(c.request()).protocol(Protocol.HTTP_1_1)
                .code(if(kind=="503")503 else 200).message("fixture").body(response.toResponseBody()).build()
        }.build()
        fun cap(value: Long?) = store().setBudget("deepseek",value?.div(1_000_000.0))
        fun call(bound: Long?, response: String = "known", tokens: Long = 100): Throwable? {
            kind = response; output=tokens
            return runCatching { client.newCall(Request.Builder().url("https://fixture.invalid/meter")
                .tag(SpendBound::class.java,bound?.let(::SpendBound)).build()).execute().close() }.exceptionOrNull()
        }
        fun status() = store().statusAt("deepseek",time)
        fun blocked(bound: Long?) { val before=wire
            assertTrue(call(bound) is SpendMeter.BudgetReached); assertEquals(before,wire) }
        fun exact(known: Long, unknown: Long?) {
            val s=status(); assertEquals(known,s.month); assertEquals(unknown,s.atMost)
        }
    }
    @Test fun exactKnownSettlementConservesBudgetAcrossSequentialAdmissions() {
        val f=Fixture();f.cap(180)
        repeat(3) { assertNull(f.call(60)); f.exact(60L*(it+1),null) }
        f.blocked(1);assertEquals(3,f.wire)
    }
    @Test fun boundedLossAndKnownReplyShareSameCapNotSeparateCounters() {
        val f=Fixture(); f.cap(180)
        assertTrue(f.call(70,"timeout") is java.net.SocketTimeoutException)
        f.exact(0,70);assertNull(f.call(60));f.exact(60,70)
        f.blocked(51);assertNull(f.call(50,tokens=50));f.exact(90,70);f.blocked(21)
    }
    @Test fun missingUsageAndInvalidUsageKeepTheirUpperBounds() {
        val f=Fixture();f.cap(150)
        assertNull(f.call(40,"unknown"));assertNull(f.call(50,"bad-usage"));f.exact(0,90)
        f.blocked(61);assertNull(f.call(60));f.exact(60,90);f.blocked(1)
    }
    @Test fun failedServerReplyNotFreeButDnsDoesNotAddUnknownCharge() {
        val f=Fixture();f.cap(100)
        assertTrue(f.call(100,"dns") is UnknownHostException);f.exact(0,null)
        assertNull(f.call(40,"503"));f.exact(0,40)
        assertNull(f.call(60));f.exact(60,40);f.blocked(1)
    }
    @Test fun lateCapCannotEraseEarlierBoundlessUsage() {
        val f=Fixture();assertNull(f.call(null,"unknown"));f.cap(100)
        assertTrue(f.status().beyondCounting);f.blocked(1);f.cap(null);assertNull(f.call(60));f.exact(60,null)
    }
    @Test fun monthRolloverSeparatesSettledTotalsAndKeepsOwnerCap() {
        val f=Fixture();f.cap(60);f.time=Instant.parse("2026-12-31T23:59:59Z")
        assertNull(f.call(60));f.blocked(1)
        f.time=Instant.parse("2027-01-01T00:00:00Z");assertNull(f.call(60));f.blocked(1)
        assertEquals(60L,f.store().status("deepseek",LocalDate.parse("2026-12-31")).month)
        assertEquals(60L,f.store().status("deepseek",LocalDate.parse("2027-01-01")).month)
    }
    @Test fun dayRolloverDoesNotResetMonthlyAdmission() {
        val f=Fixture();f.cap(120);assertNull(f.call(60))
        f.time=Instant.parse("2026-12-13T12:00:00Z")
        assertEquals(0L,f.status().day);assertEquals(60L,f.status().month)
        assertNull(f.call(60));assertEquals(60L,f.status().day);f.blocked(1)
    }
    @Test fun otherProviderAccountCannotSpendOrEraseDeepSeekCap() {
        val f=Fixture();f.cap(60)
        f.store().record("backup",f.time,Long.MAX_VALUE);f.store().record("gemini",f.time,null)
        assertNull(f.call(60));f.blocked(1);f.exact(60,null)
        assertEquals(Long.MAX_VALUE,f.store().statusAt("backup",f.time).month)
        assertTrue(f.store().statusAt("gemini",f.time).unknownMonth)
    }
    @Test fun ownerCapReductionDoesNotResetAlreadySettledAmounts() {
        val f=Fixture();f.cap(200);assertNull(f.call(60));f.cap(50);f.blocked(1)
        f.cap(120);assertNull(f.call(60));f.blocked(1);f.exact(120,null)
    }
    @Test fun boundedUnknownOverflowAndKnownOverflowNeverBecomeNegativeCredit() {
        val f=Fixture();f.store().record("deepseek",f.time,null,Long.MAX_VALUE)
        f.store().record("deepseek",f.time,null,1);f.cap(100)
        assertTrue(f.status().beyondCounting);f.blocked(1)
        f.store().record("deepseek",f.time,Long.MAX_VALUE)
        f.store().record("deepseek",f.time,1)
        assertEquals(Long.MAX_VALUE,f.status().month);f.blocked(1)
    }
}
