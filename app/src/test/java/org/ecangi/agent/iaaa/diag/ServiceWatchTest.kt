package org.ecangi.agent.iaaa.diag

import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.ecangi.agent.iaaa.composio.ComposioError
import org.ecangi.agent.iaaa.composio.ComposioFailure
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test
import java.io.IOException
import java.util.Collections
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

class ServiceWatchTest {
    private val server = MockWebServer()
    private val seen: MutableList<Pair<Service, Fault?>> = Collections.synchronizedList(ArrayList())
    private val deep = Service(Service.Kind.DEEPSEEK)
    private val note = ServiceWatch.note
    private val online = ServiceWatch.online

    @Before fun listen() { ServiceWatch.note = { s, f -> seen += s to f }; ServiceWatch.online = { true } }
    @After fun close() { ServiceWatch.note = note; ServiceWatch.online = online; server.shutdown() }

    private fun client(change: OkHttpClient.Builder.() ->
        Unit = {}) = OkHttpClient.Builder().retryOnConnectionFailure(false)
        .eventListenerFactory(ServiceWatchDeadline.factory())
        .addInterceptor(ServiceWatch.on(Service.Kind.DEEPSEEK)).apply(change).build()
    private fun ask(client: OkHttpClient = client()) = client.newCall(Request.Builder().url(server.url("/")).build())

    @Test fun `answers and refusals are told apart`() {
        listOf(200, 401, 402, 429, 503, 404, 400).forEach { server.enqueue(MockResponse().setResponseCode(it)) }
        repeat(7) { ask().execute().close() }
        assertEquals(listOf(deep to null, deep to Fault.KEY_REFUSED, deep to Fault.NO_BALANCE, deep to Fault.LIMIT,
            deep to Fault.SERVER), seen)
    }

    @Test fun `a broken connection counts only when the phone itself is online`() {
        repeat(2) { server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST)) }
        assertThrows(IOException::class.java) { ask().execute() }
        assertEquals(listOf(deep to Fault.UNREACHABLE), seen)
        ServiceWatch.online = { false }
        assertThrows(IOException::class.java) { ask().execute() }
        assertEquals("no network is not the fault of the service", 1, seen.size)
    }

    @Test fun `a late answer is a timeout, whichever limit ended it`() {
        repeat(2) { server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE)) }
        assertThrows(IOException::class.java) { ask(client { readTimeout(200, TimeUnit.MILLISECONDS) }).execute() }
        assertThrows(IOException::class.java) { ask(client { callTimeout(200, TimeUnit.MILLISECONDS) }).execute() }
        assertEquals(listOf(deep to Fault.TIMEOUT, deep to Fault.TIMEOUT), seen)
    }

    @Test fun `his Stop is not a failure of the service`() {
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
        val call = ask()
        thread { server.takeRequest(5, TimeUnit.SECONDS); call.cancel() }
        assertThrows(IOException::class.java) { call.execute() }
        assertEquals(emptyList<Any>(), seen)
    }

    @Test fun malformedKnownSearchResponseCannotMarkTheServiceWorking() {
        var body = """{"success":false,"error":{"code":"SYNTHETIC"},"results":[]}"""
        val exa = Service(Service.Kind.EXA)
        val client = OkHttpClient.Builder().addInterceptor(ServiceWatch.on(Service.Kind.EXA)).addInterceptor { chain ->
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200)
                .message("local fixture").body(body.toResponseBody()).build()
        }.build()
        val request = Request.Builder().url("https://api.exa.ai/search").build()
        client.newCall(request).execute().close()
        assertEquals(listOf(exa to Fault.SERVER), seen)
        body = """{"results":[]}"""
        client.newCall(request).execute().close()
        assertEquals(listOf(exa to Fault.SERVER, exa to null), seen)
    }

    @Test fun `a request Eagle itself refused says nothing about the service`() {
        val guarded = client { addInterceptor { throw ComposioFailure(ComposioError.AUTH) } }
        assertThrows(IOException::class.java) { ask(guarded).execute() }
        assertEquals(emptyList<Any>(), seen)
    }

    @Test fun `the mailbox is watched too`() {
        assertEquals(7, ServiceWatch.mailbox { 7 })
        fun fails(e: ComposioFailure) { assertThrows(ComposioFailure::class.java) { ServiceWatch.mailbox { throw e } } }
        fails(ComposioFailure(ComposioError.AUTH)); fails(ComposioFailure.network(timedOut = true))
        fails(ComposioFailure.network(timedOut = false)); fails(ComposioFailure(ComposioError.NOT_FOUND))
        ServiceWatch.online = { false }
        fails(ComposioFailure.network(timedOut = false))
        assertEquals(listOf(null, Fault.KEY_REFUSED, Fault.TIMEOUT, Fault.UNREACHABLE), seen.map { it.second })
    }
    @Test fun callDeadlineIncludesTimeBeforeTheHealthInterceptor() {
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
        val failures = java.util.concurrent.atomic.AtomicInteger()
        val listener = object : okhttp3.EventListener() {
            override fun callFailed(call: okhttp3.Call, ioe: IOException) { failures.incrementAndGet() }
        }
        val watched = OkHttpClient.Builder().retryOnConnectionFailure(false)
            .eventListenerFactory(ServiceWatchDeadline.factory(okhttp3.EventListener.Factory { listener }))
            .callTimeout(200, TimeUnit.MILLISECONDS)
            .addInterceptor { chain ->
                Thread.sleep(100)
                chain.proceed(chain.request())
            }
            .addInterceptor(ServiceWatch.on(Service.Kind.DEEPSEEK)).build()
        val failure = assertThrows(IOException::class.java) { ask(watched).execute() }
        assertEquals("timeout", failure.message)
        assertEquals(1, failures.get())
        assertEquals(listOf(deep to Fault.TIMEOUT), seen)
    }
    @Test fun explicitCancellationWithAWholeCallDeadlineDoesNotCreateAServiceFault() {
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
        val call = ask(client { callTimeout(5, TimeUnit.SECONDS) })
        val cancel = thread { server.takeRequest(2, TimeUnit.SECONDS); call.cancel() }
        assertThrows(IOException::class.java) { call.execute() }
        cancel.join()
        assertEquals(emptyList<Any>(), seen)
    }
}
