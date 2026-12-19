package org.ecangi.agent.iaaa.mcp

import org.junit.Assert.*
import org.junit.Test
import java.net.InetAddress
import java.net.UnknownHostException

class McpTransportTest {
    private val url = "https://tools.example.com/mcp"
    private fun codeOf(block: () -> Unit): String = try { block(); "no failure" } catch (e: McpFailure) { e.code }

    @Test fun onlyPlainHttpsUrlsAreAccepted() {
        listOf("http://a.example.com/mcp", "https://user:pw@a.example.com/mcp", "https://a.example.com/mcp#x", "file:///data", "x").forEach {
            assertEquals(it, "BAD_URL", codeOf { McpTransport.checkedUri(it) })
        }
        assertEquals("tools.example.com", McpTransport.checkedUri(url).host)
    }

    @Test fun sessionAndProtocolAreRememberedAndSent() {
        val fake = FakeMcpServer(); val transport = McpTransport(fake.client())
        val session = McpTransport.Session(url)
        transport.post(session, McpJsonRpc.request(1, "initialize"), null)
        assertEquals("sess-1", session.id)
        session.protocol = "2025-11-25"
        transport.post(session, McpJsonRpc.request(2, "tools/list"), "tok")
        assertEquals("sess-1", fake.sessionHeaders.last()); assertEquals("2025-11-25", fake.protocolHeaders.last())
        assertEquals("Bearer tok", fake.authHeaders.last()); assertNull(fake.authHeaders.first())
    }

    @Test fun anAcceptedNotificationHasNoBody() {
        val transport = McpTransport(FakeMcpServer().client())
        assertNull(transport.post(McpTransport.Session(url), McpJsonRpc.notification("notifications/initialized"), null))
    }

    @Test fun statusCodesBecomeNamedFailures() {
        fun code(status: Int): String { val s = FakeMcpServer().apply { this.status = status }
            return codeOf { McpTransport(s.client()).post(McpTransport.Session(url), McpJsonRpc.request(1, "x"), null) } }
        assertEquals("REDIRECT", code(302)); assertEquals("AUTH", code(401)); assertEquals("AUTH", code(403))
        assertEquals("RATE_LIMITED", code(429)); assertEquals("HTTP_500", code(500))
    }

    @Test fun aHugeAnswerIsRefused() {
        val fake = FakeMcpServer().apply { bigBody = 300 }
        assertEquals("TOO_LARGE", codeOf { McpTransport(fake.client(), maxBytes = 200).post(McpTransport.Session(url), McpJsonRpc.request(1, "initialize"), null) })
    }

    @Test fun onlyPublicAddressesResolve() {
        fun dns(vararg ips: String) = McpTransport.publicOnly { ips.map { InetAddress.getByName(it) } }
        assertEquals(1, dns("8.8.8.8").lookup("x").size)
        listOf("127.0.0.1", "10.0.0.5", "192.168.1.9", "169.254.1.1", "0.0.0.0").forEach {
            try { dns(it).lookup("x"); fail("$it must be refused") } catch (_: UnknownHostException) { }
        }
        try { dns("8.8.8.8", "10.0.0.1").lookup("x"); fail("a mixed answer must be refused") } catch (_: UnknownHostException) { }
    }

    @Test fun literalAddressesLocalNamesAndOddPortsAreRefusedBeforeAnyLookup() {
        listOf("https://127.0.0.1/mcp", "https://169.254.169.254/latest", "https://[::1]/mcp", "https://localhost/mcp",
            "https://intranet/mcp", "https://printer.local/mcp", "https://a.example.com:8443/mcp", "https://10.0.0.5:443/x").forEach {
            assertEquals(it, "BAD_URL", codeOf { McpTransport.checkedUri(it) })
        }
        assertEquals("a.example.com", McpTransport.checkedUri("https://a.example.com:443/mcp").host)
    }

    @Test fun oneServerHasOneSpelling() {
        assertEquals(McpTransport.canonicalUrl("https://a.example.com/mcp"), McpTransport.canonicalUrl("https://A.Example.com./mcp"))
        assertEquals("https://a.example.com/", McpTransport.canonicalUrl("https://a.example.com"))
    }

    @Test fun aStoppedRequestEndsAsCancelledNotAsAHang() {
        val slow = okhttp3.OkHttpClient.Builder().addInterceptor { chain ->
            McpTransport.cancelAll(); chain.proceed(chain.request()) }.build()
        assertNotEquals("no failure", codeOf { McpTransport(slow).post(McpTransport.Session(url), McpJsonRpc.request(1, "x"), null) })
    }
}
