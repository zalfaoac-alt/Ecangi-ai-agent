package org.ecangi.agent.iaaa.provider

import android.content.SharedPreferences
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.CancellationException
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.ecangi.agent.iaaa.deepmemory.FakePreferences
import org.ecangi.agent.iaaa.modules.WorkLease
import org.ecangi.agent.iaaa.spend.SpendMeter
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneOffset
import java.time.Instant

/** Read fresh persisted preferences at the synthetic transport boundary, before a response can settle. */
class BackupDurableAdmissionTest {
    private val account = SpendMeter.BACKUP
    private val data = mutableMapOf<String, Any?>()
    private fun store() = SpendMeter.Store(FakePreferences(data), ZoneOffset.UTC)
    private val model = BackupModel("synthetic", "https://synthetic.invalid/v1", "fixture", BackupModel.Prices(
        0.0, 60.0 / 8192.0))
    private val success = """{"choices":[{"message":{"content":"fixture"}}],"usage":{"prompt_tokens":0,"completion_tokens":8192}}"""

    @Test fun freshStoreSeesDurableBoundBeforeCompatibleTransportReturns() = runBlocking {
        val writer = store()
        writer.setBudget(account, 0.000100)
        var atWire: SpendMeter.Status? = null
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            atWire = store().status(account)
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("synthetic")
                .body(success.toResponseBody()).build()
        }.build()
        try {
            val provider = OpenAiCompatibleProvider(model, "synthetic", BackupMind.meter(writer, { "unknown" },
                { "budget" }), client)
            provider.complete(JSONArray(), JSONArray(), "auto")
            assertNotNull(atWire)
            assertEquals(0L, atWire!!.month)
            assertTrue(atWire!!.unknownMonth)
            assertEquals(60L, atWire!!.atMost)
            assertEquals(60L, store().status(account).month)
            assertFalse(store().status(account).unknownMonth)
        } finally { client.dispatcher.executorService.shutdown(); client.connectionPool.evictAll() }
    }

    @Test fun definiteRejectionReleasesReservationAndNextRequestStillFits() = runBlocking {
        val writer = store()
        writer.setBudget(account, 0.000100)
        var wires = 0
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            wires++
            val code = if (wires == 1) 401 else 200
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(code).message("synthetic")
                .body((if (code == 200) success else """{"error":{"message":"denied"}}""").toResponseBody()).build()
        }.build()
        try {
            val provider = OpenAiCompatibleProvider(model, "synthetic", BackupMind.meter(writer, { "unknown" },
                { "budget" }), client)
            assertTrue(runCatching { provider.complete(JSONArray(), JSONArray(), "auto") }.isFailure)
            assertFalse(store().status(account).unknownMonth)
            assertEquals(0L, store().status(account).month)
            provider.complete(JSONArray(), JSONArray(), "auto")
            assertEquals(2, wires)
            assertEquals(60L, store().status(account).month)
        } finally { client.dispatcher.executorService.shutdown(); client.connectionPool.evictAll() }
    }

    @Test fun stopBeforeWireReleasesBothAggregateAndMirrorHolds() = runBlocking {
        val writer = store()
        writer.setBudget(account, 0.000100)
        val mirror = "synthetic_profile"
        var wires = 0
        val client = OkHttpClient.Builder().addInterceptor { wires++; error("wire must not be reached") }.build()
        val meter = MirroredModelMeter(BackupMind.meter(writer, { "unknown" }, { "budget" }), writer, listOf(mirror))
        try {
            val provider = OpenAiCompatibleProvider(model, "synthetic", meter, client)
            val error = withContext(WorkLease { false }) {
                runCatching { provider.complete(JSONArray(), JSONArray(), "auto") }.exceptionOrNull()
            }
            assertTrue(error is CancellationException)
            assertEquals(0, wires)
            for (name in listOf(account, mirror)) {
                assertEquals(0L, store().status(name).month)
                assertFalse(store().status(name).unknownMonth)
            }
        } finally { client.dispatcher.executorService.shutdown(); client.connectionPool.evictAll() }
    }

    @Test fun profileAndQuotaMirrorsAreConservativeAtWireAndSettleExactlyOnce() = runBlocking {
        val writer = store()
        writer.setBudget(account, 0.000100)
        val accounts = listOf(account, "synthetic_profile", "synthetic_quota_group")
        var wire = emptyList<SpendMeter.Status>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            wire = accounts.map { store().status(it) }
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("synthetic")
                .body(success.toResponseBody()).build()
        }.build()
        val meter = MirroredModelMeter(BackupMind.meter(writer, { "unknown" }, { "budget" }), writer, accounts.drop(1))
        try {
            OpenAiCompatibleProvider(model, "synthetic", meter, client).complete(JSONArray(), JSONArray(), "auto")
            assertEquals(3, wire.size)
            wire.forEach { assertEquals(0L, it.month); assertTrue(it.unknownMonth); assertEquals(60L, it.atMost) }
            accounts.forEach { assertEquals(60L, store().status(it).month)
                assertFalse(store().status(it).unknownMonth) }
        } finally { client.dispatcher.executorService.shutdown(); client.connectionPool.evictAll() }
    }

    @Test fun failedDurableReservationPreventsCompatibleWire() = runBlocking {
        val actual = FakePreferences(data)
        SpendMeter.Store(actual, ZoneOffset.UTC).setBudget(account, 0.000100)
        val failing = object : SharedPreferences by actual {
            override fun edit(): SharedPreferences.Editor {
                val editor = actual.edit()
                // Android Editor methods are fluent: return this fault-injecting editor, not the delegate.
                return object : SharedPreferences.Editor by editor {
                    override fun putLong(key: String?, value: Long) = apply { editor.putLong(key, value) }
                    override fun putBoolean(key: String?, value: Boolean) = apply { editor.putBoolean(key, value) }
                    override fun remove(key: String?) = apply { editor.remove(key) }
                    override fun commit() = false
                }
            }
        }
        val writer = SpendMeter.Store(failing, ZoneOffset.UTC)
        var wires = 0
        val client = OkHttpClient.Builder().addInterceptor { wires++; error("must not dispatch") }.build()
        try {
            val provider = OpenAiCompatibleProvider(model, "synthetic", BackupMind.meter(writer, { "unknown" },
                { "budget" }), client)
            assertTrue(runCatching { provider.complete(JSONArray(), JSONArray(), "auto") }
                .exceptionOrNull() is SpendMeter.BudgetReached)
            assertEquals(0, wires)
        } finally { client.dispatcher.executorService.shutdown(); client.connectionPool.evictAll() }
    }

    @Test fun oneSampledInstantKeepsMirrorsAndAggregateInTheSameMonth() {
        val writer = store()
        writer.setBudget(account, 1.0)
        val old = Instant.parse("2026-12-31T23:59:59Z")
        val next = Instant.parse("2027-01-01T00:00:01Z")
        val mirror = "synthetic_profile"
        val meter = MirroredModelMeter(BackupMind.meter(writer, { "unknown" }, { "budget" }), writer, listOf(mirror))
        val attempt = meter.beginAttempt(60, old)
        for (name in listOf(account, mirror)) {
            assertTrue(store().statusAt(name, old).unknownMonth)
            assertFalse(store().statusAt(name, next).unknownMonth)
        }
        attempt.settle(60)
        for (name in listOf(account, mirror)) {
            assertEquals(60L, store().statusAt(name, old).month)
            assertFalse(store().statusAt(name, old).unknownMonth)
            assertEquals(0L, store().statusAt(name, next).month)
        }
    }

}
