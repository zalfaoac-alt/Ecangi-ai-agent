package org.ecangi.agent.iaaa.spend

import org.ecangi.agent.iaaa.deepmemory.FakePreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneOffset
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.Protocol
import okhttp3.ResponseBody.Companion.toResponseBody

class DurableSpendReservationTest {
    private val account = SpendMeter.DEEPSEEK
    private val at = Instant.parse("2026-12-29T10:00:00Z")
    private val data = mutableMapOf<String, Any?>()
    private fun store() = SpendMeter.Store(FakePreferences(data), ZoneOffset.UTC)
    private fun meter(s: SpendMeter.Store = store()) = SpendInterceptor(
        { s.statusAt(account, at) }, { t, m -> s.record(account, t, m) }, { "budget" }, { at },
        admission = SpendInterceptor.Admission({ s.statusAt(account, it) }, s))
    // At this time, 10 output tokens cost 6 micros (flash, off peak).
    private fun request(bound: Long?) = Request.Builder().url("https://synthetic.invalid/")
        .tag(SpendBound::class.java, bound?.let(::SpendBound)).build()

    @Test fun uncompletedReservationSurvivesOpeningANewStoreAndRejectsOverBudgetBeforeWire() {
        val s = store()
        s.setBudget(account, 0.000100)
        val dropped = s.reserve(account, at, 80) {}
        val restored = store()
        assertTrue(restored.statusAt(account, at).unknownMonth)
        assertEquals(80L, restored.statusAt(account, at).atMost)
        var sent = 0
        val client = OkHttpClient.Builder().addInterceptor(meter(restored)).addInterceptor {
            sent++
            error("must not enter the synthetic wire")
        }.build()
        assertTrue(runCatching { client.newCall(request(40)).execute() }.exceptionOrNull() is SpendMeter.BudgetReached)
        assertEquals(0, sent)
        assertTrue(s.finish(dropped, null, false))
    }

    @Test fun receiptAtomicallyReplacesHoldAndIsIdempotent() {
        val s = store()
        val ticket = s.reserve(account, at, 80) {}
        assertTrue(store().finish(ticket, 35, false))
        assertFalse(store().finish(ticket, 35, false))
        val status = store().statusAt(account, at)
        assertEquals(35L, status.month)
        assertFalse(status.unknownMonth)
        assertNull(status.atMost)
    }

    @Test fun unknownCostRetainsBoundAndOtherAccountsAndMonthsAreSeparate() {
        val s = store()
        val ticket = s.reserve(account, at, 80) {}
        assertTrue(s.finish(ticket, null, true))
        assertEquals(80L, store().statusAt(account, at).atMost)
        assertTrue(store().statusAt(account, at).unknownMonth)
        assertFalse(store().statusAt(SpendMeter.BACKUP, at).unknownMonth)
        assertFalse(store().statusAt(account, Instant.parse("2027-01-01T00:00:00Z")).unknownMonth)
    }

    @Test fun successfulReplyReplacesReservationBeforeTheNextRequest() {
        val s = store()
        s.setBudget(account, 0.000100)
        var entered = false
        val client = OkHttpClient.Builder().addInterceptor(meter(s)).addInterceptor { chain ->
            entered = true
            assertEquals(80L, store().statusAt(account, at).atMost)
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("synthetic")
                .body("""{"model":"deepseek-flash","usage":{"prompt_tokens":0,"prompt_cache_hit_tokens":0,"completion_tokens":10}}""".toResponseBody()).build()
        }.build()
        client.newCall(request(80)).execute().close()
        assertTrue(entered)
        assertEquals(6L, store().statusAt(account, at).month)
        assertFalse(store().statusAt(account, at).unknownMonth)
    }

    @Test fun separateInterceptorsShareReservationsAndOnlyOneCanUseTheSameRemainingBudget() {
        val s = store()
        s.setBudget(account, 0.000100)
        val inner = OkHttpClient.Builder().addInterceptor(meter(store())).addInterceptor {
            error("second attempt must never reach wire")
        }.build()
        val outer = OkHttpClient.Builder().addInterceptor(meter(s)).addInterceptor { chain ->
            assertTrue(runCatching { inner.newCall(request(30)).execute() }
                .exceptionOrNull() is SpendMeter.BudgetReached)
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(429).message("synthetic")
                .body("".toResponseBody()).build()
        }.build()
        outer.newCall(request(80)).execute().close()
        assertFalse(store().statusAt(account, at).unknownMonth)
        assertEquals(0L, store().statusAt(account, at).month)
    }

    @Test fun interruptedStreamRetainsItsBoundAndARequestWithoutABoundNeverLeaves() {
        val s = store()
        s.setBudget(account, 1.0)
        val client = OkHttpClient.Builder().addInterceptor(meter(s)).addInterceptor { chain ->
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("synthetic")
                .header("Content-Type", "text/event-stream").body("data: {}\n\n".toResponseBody()).build()
        }.build()
        client.newCall(request(80)).execute().use { it.body?.string() }
        assertEquals(80L, store().statusAt(account, at).atMost)
        assertTrue(runCatching { client.newCall(request(null)).execute() }
            .exceptionOrNull() is SpendMeter.BudgetReached)
        assertEquals(80L, store().statusAt(account, at).atMost)
        s.setBudget(account, null)
        assertTrue(runCatching { client.newCall(request(80)).execute() }.exceptionOrNull() is SpendMeter.BudgetReached)
    }

    @Test fun failedReservationCommitDoesNotReachWire() {
        val disk = DurablePreferences()
        val s = SpendMeter.Store(disk.open(), ZoneOffset.UTC)
        s.setBudget(account, 1.0)
        disk.failNext = true
        val client = OkHttpClient.Builder().addInterceptor(meter(s)).addInterceptor {
            error("reservation commit failed: must never reach wire")
        }.build()
        assertTrue(runCatching { client.newCall(request(80)).execute() }.exceptionOrNull() is SpendMeter.BudgetReached)
        assertTrue(s.statusAt(account, at).accountingInvalid)
        assertFalse(SpendMeter.Store(disk.open(), ZoneOffset.UTC).statusAt(account, at).unknownMonth)
    }

    @Test fun failedSettlementCommitLeavesReservationOnDiskAndCannotRefundItAfterRestart() {
        val disk = DurablePreferences()
        val s = SpendMeter.Store(disk.open(), ZoneOffset.UTC)
        s.setBudget(account, 0.000100)
        val ticket = s.reserve(account, at, 80) {}
        disk.failNext = true
        assertFalse(s.finish(ticket, 35, false))
        assertTrue(s.statusAt(account, at).accountingInvalid)
        val reopened = SpendMeter.Store(disk.open(), ZoneOffset.UTC)
        assertEquals(80L, reopened.statusAt(account, at).atMost)
        assertEquals(0L, reopened.statusAt(account, at).month)
        val client = OkHttpClient.Builder().addInterceptor(meter(reopened)).addInterceptor {
            error("settlement failure: must never reach wire")
        }.build()
        assertTrue(runCatching { client.newCall(request(40)).execute() }.exceptionOrNull() is SpendMeter.BudgetReached)
    }

    /** Simulates Android's published in-process changes even if disk commit fails. */
    private class DurablePreferences {
        private var disk = mutableMapOf<String, Any?>()
        var failNext = false
        fun open(): android.content.SharedPreferences {
            val live = disk.toMutableMap()
            return object : android.content.SharedPreferences by FakePreferences(live) {
                override fun edit(): android.content.SharedPreferences.Editor {
                    val writes = mutableMapOf<String, Any?>()
                    return object : android.content.SharedPreferences.Editor by FakePreferences().edit() {
                        override fun putLong(key: String?, value: Long) = apply { writes[checkNotNull(key)] = value }
                        override fun putBoolean(key: String?, value: Boolean) = apply {
                            writes[checkNotNull(key)] = value }
                        override fun remove(key: String?) = apply { writes[checkNotNull(key)] = null }
                        override fun commit(): Boolean {
                            writes.forEach { (key, value) -> if (value == null) live.remove(key) else live[key] =
                                value }
                            if (failNext) { failNext = false; return false }
                            disk = live.toMutableMap()
                            return true
                        }
                    }
                }
            }
        }
    }

}
