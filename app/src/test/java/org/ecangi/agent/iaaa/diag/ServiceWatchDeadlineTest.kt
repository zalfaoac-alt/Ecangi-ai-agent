package org.ecangi.agent.iaaa.diag

import okhttp3.Call
import okhttp3.EventListener
import okhttp3.Handshake
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Test
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy

class ServiceWatchDeadlineTest {
    @Test fun wrappedListenerPreservesTlsCacheAndFailureEvidenceWithoutNetwork() {
        val request = Request.Builder().url("https://fixture.invalid/").build()
        val call = OkHttpClient().newCall(request)
        val fixtureResponse = Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
            .code(200).message("synthetic").build()
        val address = InetSocketAddress(InetAddress.getLoopbackAddress(), 443)
        val failure = IOException("synthetic")
        val events = mutableListOf<String>()
        val delegate = object : EventListener() {
            override fun secureConnectStart(call: Call) { events += "tls-start" }
            override fun secureConnectEnd(call: Call, handshake: Handshake?) {
                assertEquals(null, handshake)
                events += "tls-end"
            }
            override fun connectFailed(call: Call, inetSocketAddress: InetSocketAddress, proxy: Proxy,
                                       protocol: Protocol?, ioe: IOException) {
                assertEquals(address, inetSocketAddress)
                assertSame(Proxy.NO_PROXY, proxy)
                assertEquals(Protocol.HTTP_1_1, protocol)
                assertSame(failure, ioe)
                events += "connect-failed"
            }
            override fun requestFailed(call: Call, ioe: IOException) {
                assertSame(failure, ioe)
                events += "request-failed"
            }
            override fun satisfactionFailure(call: Call, response: Response) {
                assertSame(fixtureResponse, response)
                events += "satisfaction-failure"
            }
            override fun cacheHit(call: Call, response: Response) { events += "cache-hit" }
            override fun cacheMiss(call: Call) { events += "cache-miss" }
            override fun cacheConditionalHit(call: Call, cachedResponse: Response) { events += "cache-conditional" }
        }
        val wrapped = ServiceWatchDeadline.factory(EventListener.Factory { observed ->
            assertSame(call, observed)
            delegate
        }).create(call)
        wrapped.callStart(call)
        wrapped.secureConnectStart(call)
        wrapped.secureConnectEnd(call, null)
        wrapped.connectFailed(call, address, Proxy.NO_PROXY, Protocol.HTTP_1_1, failure)
        wrapped.requestFailed(call, failure)
        wrapped.satisfactionFailure(call, fixtureResponse)
        wrapped.cacheHit(call, fixtureResponse)
        wrapped.cacheMiss(call)
        wrapped.cacheConditionalHit(call, fixtureResponse)
        wrapped.callEnd(call)
        assertFalse(ServiceWatchDeadline.defer(call, Service(Service.Kind.DEEPSEEK)))
        assertEquals(listOf("tls-start", "tls-end", "connect-failed", "request-failed",
            "satisfaction-failure", "cache-hit", "cache-miss", "cache-conditional"), events)
    }
}
