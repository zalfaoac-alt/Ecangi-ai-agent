package org.ecangi.agent.iaaa.composio

import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.ecangi.agent.iaaa.mcp.McpFailure
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ComposioDiscoveryTest {
    private var sent = 0
    private val http = OkHttpClient.Builder().addInterceptor { chain ->
        sent++
        Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("ok")
            .body("x".toResponseBody()).build()
    }.build()
    private fun call() = http.newCall(Request.Builder().url("https://example.com/").build())
    private val fence = ComposioDispatchFence()

    @Test fun nothingIsSentOnceTheSearchLostItsPermission() {
        var live = true
        val search = ComposioDiscovery { live }
        assertEquals("x", fence.discover(search) { fence.exchange(call()) { it.body!!.string() } })
        live = false
        val refused = runCatching { fence.discover(search) { fence.exchange(call()) { "sent" } } }.exceptionOrNull()
        assertTrue(refused is McpFailure); assertEquals(1, sent)
    }

    @Test fun cancelAllEndsRunningSearchesForGoodAndOrdinaryCallsAreUntouched() {
        val search = ComposioDiscovery { true }
        val running = call()
        search.track(running) { ComposioDiscovery.cancelAll() }
        assertTrue(running.isCanceled()); assertFalse(search.isLive())
        assertEquals("ok", fence.exchange(call()) { it.message })
    }
}
