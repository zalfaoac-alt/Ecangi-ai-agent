package com.ecangi.agent.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLHandshakeException

class ResilientNetworkClientTest {
    @Test fun categoriesHaveDeterministicOwnerVisibleMessages() {
        assertEquals(NetworkErrorCategory.DNS_UNREACHABLE,
            NetworkDiagnostics.category(UnknownHostException("missing")))
        assertEquals(NetworkErrorCategory.CONNECTION_REFUSED_OR_DROPPED,
            NetworkDiagnostics.category(ConnectException("refused")))
        assertEquals(NetworkErrorCategory.TIMEOUT,
            NetworkDiagnostics.category(SocketTimeoutException("slow")))
        assertEquals(NetworkErrorCategory.TLS_ERROR,
            NetworkDiagnostics.category(SSLHandshakeException("handshake")))
        assertTrue(NetworkDiagnostics.diagnostic(NetworkErrorCategory.HTTP_CLIENT_OR_SERVER_ERROR, 401)
            .contains("credentials"))
        assertTrue(NetworkDiagnostics.diagnostic(NetworkErrorCategory.HTTP_CLIENT_OR_SERVER_ERROR, 429)
            .contains("quota"))
    }

    @Test fun onlyTransientHttpFailuresAreRetryable() {
        for (code in listOf(408, 429, 500, 502, 503))
            assertTrue(NetworkDiagnostics.shouldRetry(code))
        for (code in listOf(200, 201, 400, 401, 403, 404, 422))
            assertFalse(NetworkDiagnostics.shouldRetry(code))
    }

    @Test fun rejectsPrivateDnsDestinations() {
        assertFalse(PublicEndpointDns.isPublic(java.net.InetAddress.getByName("127.0.0.1")))
        assertFalse(PublicEndpointDns.isPublic(java.net.InetAddress.getByName("192.168.1.1")))
        assertFalse(PublicEndpointDns.isPublic(java.net.InetAddress.getByName("10.0.0.2")))
        assertTrue(PublicEndpointDns.isPublic(java.net.InetAddress.getByName("8.8.8.8")))
    }

    @Test(expected = IllegalArgumentException::class)
    fun transportDisallowsUnboundedRetries() {
        ResilientNetworkClient(maxRetries = 30)
    }
}
