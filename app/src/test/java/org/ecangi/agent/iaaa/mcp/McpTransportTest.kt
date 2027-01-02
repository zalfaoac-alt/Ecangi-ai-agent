package org.ecangi.agent.iaaa.mcp

import okio.buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.net.InetAddress
import java.net.UnknownHostException

class McpTransportTest {
    private val url = "https://tools.example.com/mcp"
    private fun codeOf(block: () -> Unit): String = try { block(); "no failure" } catch (e: McpFailure) { e.code }

    @Test fun onlyPlainHttpsUrlsAreAccepted() {
        listOf("http://a.example.com/mcp", "https://user:pw@a.example.com/mcp", "https://a.example.com/mcp#x",
            "file:///data", "x").forEach {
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
        assertNull(transport.post(McpTransport.Session(url), McpJsonRpc.notification("notifications/initialized"),
            null))
    }

    @Test fun statusCodesBecomeNamedFailures() {
        fun code(status: Int): String { val s = FakeMcpServer().apply { this.status = status }
            return codeOf { McpTransport(s.client()).post(McpTransport.Session(url), McpJsonRpc.request(1, "x"),
                null) } }
        assertEquals("REDIRECT", code(302)); assertEquals("AUTH", code(401)); assertEquals("AUTH", code(403))
        assertEquals("RATE_LIMITED", code(429)); assertEquals("HTTP_500", code(500))
    }

    @Test fun aHugeAnswerIsRefused() {
        val fake = FakeMcpServer().apply { bigBody = 300 }
        assertEquals("TOO_LARGE", codeOf { McpTransport(fake.client(), maxBytes = 200).post(McpTransport.Session(url),
            McpJsonRpc.request(1, "initialize"), null) })
    }

    @Test fun onlyPublicAddressesResolve() {
        fun dns(vararg ips: String) = McpTransport.publicOnly { ips.map { InetAddress.getByName(it) } }
        assertEquals(1, dns("8.8.8.8").lookup("x").size)
        listOf("127.0.0.1", "10.0.0.5", "192.168.1.9", "169.254.1.1", "0.0.0.0").forEach {
            try { dns(it).lookup("x"); fail("$it must be refused") } catch (_: UnknownHostException) { }
        }
        try { dns("8.8.8.8", "10.0.0.1").lookup("x");
            fail("a mixed answer must be refused") } catch (_: UnknownHostException) { }
    }

    @Test fun literalAddressesLocalNamesAndOddPortsAreRefusedBeforeAnyLookup() {
        listOf("https://127.0.0.1/mcp", "https://169.254.169.254/latest", "https://[::1]/mcp", "https://localhost/mcp",
            "https://intranet/mcp", "https://printer.local/mcp", "https://a.example.com:8443/mcp",
            "https://10.0.0.5:443/x").forEach {
            assertEquals(it, "BAD_URL", codeOf { McpTransport.checkedUri(it) })
        }
        assertEquals("a.example.com", McpTransport.checkedUri("https://a.example.com:443/mcp").host)
    }

    @Test fun oneServerHasOneSpelling() {
        assertEquals(McpTransport.canonicalUrl("https://a.example.com/mcp"),
            McpTransport.canonicalUrl("https://A.Example.com./mcp"))
        assertEquals("https://a.example.com/", McpTransport.canonicalUrl("https://a.example.com"))
    }

    @Test fun aStoppedRequestEndsAsCancelledNotAsAHang() {
        val slow = okhttp3.OkHttpClient.Builder().addInterceptor { chain ->
            McpTransport.cancelAll(); chain.proceed(chain.request()) }.build()
        assertNotEquals("no failure", codeOf { McpTransport(slow).post(McpTransport.Session(url),
            McpJsonRpc.request(1, "x"), null) })
    }

    private fun stream(text: String) = okio.Buffer().writeUtf8(text)
    private val answer = "data: {\"jsonrpc\":\"2.0\",\"id\":7,\"result\":{}}\n\n"

    @Test fun anEndlessLineWithoutANewlineIsRefusedWithoutBufferingIt() {
        val endless = object : okio.Source {
            var served = 0L
            override fun read(sink: okio.Buffer, byteCount: Long): Long {
                served += byteCount; sink.write(ByteArray(byteCount.toInt()) { 'a'.code.toByte() }); return byteCount
            }
            override fun timeout() = okio.Timeout.NONE
            override fun close() = Unit
        }
        val transport = McpTransport(FakeMcpServer().client(), maxBytes = 1000)
        assertEquals("TOO_LARGE", codeOf { transport.readUntilReply(endless.buffer(), 7) })
        assertTrue("read far more than the cap: ${endless.served}", endless.served < 100_000)
    }

    @Test fun aFloodOfEmptyLinesIsLinearAndStillFindsTheLaterAnswer() {
        val transport = McpTransport(FakeMcpServer().client(), maxBytes = 1_000)
        val flood = "\n".repeat(800)
        assertEquals(flood, transport.readUntilReply(stream(flood), 7))
        assertEquals(flood + answer, transport.readUntilReply(stream(flood + answer), 7))
    }

    @Test fun anEventForAnotherIdDoesNotEndTheReadAndOnlyTheRightAnswerDoes() {
        val transport = McpTransport(FakeMcpServer().client(), maxBytes = 10_000)
        val other = "data: {\"jsonrpc\":\"2.0\",\"method\":\"notifications/progress\"}\n\n"
        val tail = "data: {\"jsonrpc\":\"2.0\",\"id\":8,\"result\":{}}\n\n"
        val source = stream(other + tail + answer + "data: never read\n\n")
        assertEquals(other + tail + answer, transport.readUntilReply(source, 7))
        assertEquals("data: never read\n\n", source.readUtf8())
    }

    @Test fun theCapCountsRealBytesNotCharacters() {
        val transport = McpTransport(FakeMcpServer().client(), maxBytes = 100)
        val line = "data: " + "\u20ac".repeat(30) + "\n"   // 36 characters, 96 bytes with the newline
        assertEquals(36 + 1, line.length)
        assertEquals("TOO_LARGE", codeOf { transport.readUntilReply(stream(line + line), 7) })
    }

    @Test fun aStreamLargerThanTheCapIsRefused() {
        val transport = McpTransport(FakeMcpServer().client(), maxBytes = 100)
        assertEquals("TOO_LARGE", codeOf { transport.readUntilReply(stream("data: " + "b".repeat(200) + "\n\n"), 7) })
        assertEquals("TOO_LARGE", codeOf { transport.readUntilReply(stream("data: x\n".repeat(30)), 7) })
    }

    @Test fun aLastLineWithoutANewlineMayUseTheWholeCapAndNotAByteMore() {
        val transport = McpTransport(FakeMcpServer().client(), maxBytes = 100)
        val exact = "data: " + "a".repeat(94)
        assertEquals(exact + "\n", transport.readUntilReply(stream(exact), 7))
        assertEquals("TOO_LARGE", codeOf { transport.readUntilReply(stream(exact + "a"), 7) })
        assertEquals("TOO_LARGE", codeOf { transport.readUntilReply(stream(exact + "\n"), 7) })
    }

    @Test fun carriageReturnsCountTowardsTheCap() {
        val transport = McpTransport(FakeMcpServer().client(), maxBytes = 100)
        val exact = "data: " + "a".repeat(92) + "\r\n"
        assertEquals("data: " + "a".repeat(92) + "\n", transport.readUntilReply(stream(exact), 7))
        assertEquals("TOO_LARGE", codeOf { transport.readUntilReply(stream("a$exact"), 7) })
    }

    @Test fun brokenTextIsCountedAsItArrivedNotAsItDecodes() {
        val transport = McpTransport(FakeMcpServer().client(), maxBytes = 100)
        val broken = ByteArray(99) { 0xFF.toByte() } + '\n'.code.toByte()   // each byte decodes to a 3-byte character
        assertEquals("\uFFFD".repeat(99) + "\n", transport.readUntilReply(okio.Buffer().write(broken), 7))
    }

    @Test fun aRealConnectionLeftOpenAfterTheAnswerDoesNotHoldTheCall() {
        val done = java.util.concurrent.CountDownLatch(1)
        java.net.ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { server ->
            val serving = kotlin.concurrent.thread(isDaemon = true) {
                runCatching {
                    server.accept().use { socket ->
                        val request = socket.getInputStream().bufferedReader()
                        while (request.readLine().isNotEmpty()) Unit
                        socket.getOutputStream().apply {
                            write(("HTTP/1.1 200 OK\r\nContent-Type: text/event-stream\r\n\r\n$answer").toByteArray())
                            flush()
                        }
                        done.await(20, java.util.concurrent.TimeUnit.SECONDS)   // the server never closes first
                    }
                }
            }
            val local = okhttp3.OkHttpClient.Builder().addInterceptor { chain ->
                chain.proceed(chain.request().newBuilder().url("http://127.0.0.1:${server.localPort}/mcp").build())
            }.build()
            val start = System.nanoTime()
            val request = McpJsonRpc.request(7, "x")
            val reply = McpTransport(local).post(McpTransport.Session(url), request, null, replyTo = 7)
            assertEquals(answer, reply)
            assertTrue((System.nanoTime() - start) / 1_000_000_000 < 10)
            done.countDown()
            serving.join(5_000)
        }
    }
}
