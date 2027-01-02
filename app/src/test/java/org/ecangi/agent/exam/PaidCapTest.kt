package org.ecangi.agent.exam

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.time.Instant
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** The paid exam can be run once only: its limit is proven here, on a service that costs nothing. */
class PaidCapTest {
    private val server = MockWebServer()
    @After fun stop() = server.shutdown()

    private fun body(text: String = "hi", model: String = "deepseek-flash", most: String = ",\"max_tokens\":8192") =
        """{"model":"$model","messages":"$text"$most}"""
    private fun reply(prompt: Long = 1000, answer: Long = 1000) = MockResponse().setBody(
        """{"model":"deepseek-flash","usage":{"prompt_tokens":$prompt,"completion_tokens":$answer,"prompt_cache_hit_tokens":0}}""")
    private fun cap(micros: Long) = PaidCap(micros) { Instant.parse("2027-01-04T02:00:00Z") }
    private fun send(lane: PaidCap.Lane, body: String): Int = lane.client(UsageMeter()).newCall(
        Request.Builder().url(server.url("/"))
        .post(body.toRequestBody("application/json".toMediaType())).build()).execute().use { it.code }
    private fun refused(lane: PaidCap.Lane, body: String) = assertThrows(PaidCap.Refused::class.java) {
        send(lane, body) }

    @Test fun whatItReallyCostReplacesWhatItMightHaveCost() {
        server.enqueue(reply()); val cap = cap(20_000); val lane = cap.Lane()
        assertEquals(200, send(lane, body()))
        assertEquals(1500, cap.spentMicros); assertFalse(lane.hurt)   // 1000 x 0.30 + 1000 x 1.20, the dearest hour
    }

    @Test fun aRequestThatMightPassTheLimitNeverLeavesAndNothingFollowsIt() {
        val cap = cap(11_000); val lane = cap.Lane()                  // one answer alone may cost 9,830 + 1,200
        refused(lane, body()); assertTrue(cap.closed); assertTrue(lane.hurt)
        refused(cap.Lane(), """{"model":"deepseek-flash","max_tokens":1}""")
        assertEquals(0, server.requestCount); assertEquals(0, cap.spentMicros)
    }

    @Test fun aLostAnswerIsCountedInFullAndTheSameRequestIsNotRepeated() {
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST))
        server.enqueue(reply()); val cap = cap(1_000_000); val lane = cap.Lane()
        assertThrows(IOException::class.java) { send(lane, body()) }
        assertTrue(cap.spentMicros > 9_830); assertTrue(lane.hurt); assertEquals(1, server.requestCount)
        refused(cap.Lane(), body()); assertEquals(1, server.requestCount); assertFalse(cap.closed)
        assertEquals(200, send(cap.Lane(), body("another question")))
    }

    @Test fun anAnswerThatDoesNotSayWhatItCostKeepsItsFullAmount() {
        listOf(MockResponse().setBody("{}"), MockResponse().setResponseCode(500).setBody("{}"), MockResponse()
            .setBody("half an answ")).forEach {
            server.enqueue(it); val cap = cap(1_000_000); val lane = cap.Lane()
            send(lane, body()); assertTrue(cap.spentMicros > 9_830); assertTrue(lane.hurt)
        }
        server.enqueue(MockResponse().setResponseCode(429)); val cap = cap(1_000_000); val lane = cap.Lane()
        send(lane, body()); assertEquals(0, cap.spentMicros); assertFalse(lane.hurt)
    }

    @Test fun anAnswerDearerThanItsRequestAllowedStopsEverything() {
        server.enqueue(reply(answer = 300_000)); val cap = cap(1_000_000)
        send(cap.Lane(), body()); assertEquals(360_300, cap.spentMicros); assertTrue(cap.closed)
        refused(cap.Lane(), body("next")); assertEquals(1, server.requestCount)
    }

    @Test fun aRequestWhoseCostHasNoBoundIsNotSent() {
        listOf(body(model = "another-model"), body(most = ""), body(most = ",\"max_tokens\":0"), "not json").forEach {
            refused(cap(1_000_000).Lane(), it) }
        assertEquals(0, server.requestCount)
    }

    @Test fun manyAtOnceNeverPassTheLimitTogether() {
        repeat(40) { server.enqueue(reply(prompt = 50, answer = 8192).setBodyDelay(20, TimeUnit.MILLISECONDS)) }
        val limit = 100_000L; val cap = cap(limit); val seen = java.util.concurrent.atomic.AtomicLong()
        val pool = Executors.newFixedThreadPool(8)
        repeat(40) { n -> pool.execute { runCatching { send(cap.Lane(), body("q$n")) }
            seen.accumulateAndGet(cap.spentMicros, ::maxOf) } }
        pool.shutdown(); assertTrue(pool.awaitTermination(60, TimeUnit.SECONDS))
        assertTrue("$seen", seen.get() <= limit); assertTrue(cap.closed)
        assertTrue("real cost ${server.requestCount * 9845}", server.requestCount * 9845L <= limit)
    }
}
