package org.ecangi.agent.iaaa.composio

import okhttp3.mockwebserver.SocketPolicy
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.MockResponse
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.async
import kotlinx.coroutines.Dispatchers
import java.util.concurrent.TimeUnit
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

    private fun silentServer(block: (MockWebServer, OkHttpClient) -> Unit) = MockWebServer().use { server ->
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
        block(server, OkHttpClient.Builder().readTimeout(30, TimeUnit.SECONDS).build())
    }

    /** STR-06: Stop ends the open connection of a linked app at once; it does not wait for the server. */
    @Test fun stopEndsABlockingExchangeWithoutWaitingForTheServer() = silentServer { server, client ->
        runBlocking {
            val work = async(Dispatchers.Default) {
                stoppableExchange {
                    fence.exchange(client.newCall(Request.Builder().url(server.url("/")).build())) { it.message }
                }
            }
            assertTrue(server.takeRequest(10, TimeUnit.SECONDS) != null)
            withTimeout(5_000) { work.cancelAndJoin() }
            assertTrue(work.isCancelled)
        }
    }

    @Test fun switchingLinkedAppsOffIsAFailureOfTheCallAndNotACancelledTurn() = silentServer { server, client ->
        runBlocking {
            val work = async(Dispatchers.Default) {
                runCatching {
                    stoppableExchange {
                        ComposioCalls.exchange(client.newCall(Request.Builder().url(server.url("/")).build())) {
                            it.message }
                    }
                }
            }
            assertTrue(server.takeRequest(10, TimeUnit.SECONDS) != null)
            ComposioDiscovery.cancelAll()
            assertTrue(withTimeout(5_000) { work.await() }.exceptionOrNull() is java.io.IOException)
        }
    }

    @Test fun aMailConnectionIsClosedWithItsRequestAndOneOpenedLateIsClosedToo() {
        val closed = mutableListOf<String>()
        val calls = ComposioDiscovery { true }
        ComposioCalls.opened { closed += "nobody" }
        ComposioCalls.within(calls) { ComposioCalls.opened { closed += "open" } }
        assertTrue(closed.isEmpty())
        calls.cancel()
        ComposioCalls.within(calls) { ComposioCalls.opened { closed += "late" } }
        assertEquals(listOf("open", "late"), closed)
    }
}
