package org.ecangi.agent.iaaa

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.cancelAndJoin
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress
import java.net.UnknownHostException
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

class SafePublicPageFetcherTest {
    private data class Stub(
        val code: Int,
        val body: String = "",
        val contentType: String = "text/html",
        val location: String? = null,
        val contentRange: String? = null
    )

    private val publicAddress = InetAddress.getByAddress(byteArrayOf(8, 8, 8, 8))
    private val privateAddress = InetAddress.getByName("127.0.0.1")

    private fun client(reply: (String) -> Stub): OkHttpClient =
        OkHttpClient.Builder()
            .followRedirects(false)
            .followSslRedirects(false)
            .addInterceptor(Interceptor { chain ->
                val stub = reply(chain.request().url.toString())
                val builder = Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(stub.code)
                    .message("stub")
                    .header("Content-Type", stub.contentType)
                    .body(stub.body.toResponseBody())
                if (stub.location != null) builder.header("Location", stub.location)
                if (stub.contentRange != null) builder.header("Content-Range", stub.contentRange)
                builder.build()
            }).build()

    private fun fetcher(
        reply: (String) -> Stub,
        resolve: (String) -> List<InetAddress> = { listOf(publicAddress) }
    ) = SafePublicPageFetcher(client(reply), resolve)

    @Test fun cancellingReadWebPageCancelsItsUnderlyingOkHttpCall() = runBlocking {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val call = AtomicReference<okhttp3.Call>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            call.set(chain.call())
            entered.countDown()
            release.await(5, TimeUnit.SECONDS)
            throw IOException("test call released")
        }.build()
        val reader = SafePublicPageFetcher(client) { listOf(publicAddress) }
        val job = launch(Dispatchers.Default) { reader.fetch("https://example.org/page") }
        try {
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            job.cancelAndJoin()
            assertTrue("The network Call must be cancelled", call.get().isCanceled())
        } finally {
            release.countDown()
        }
    }

    @Test fun rejectsUnsafeUrlsBeforeDns() = runBlocking {
        var resolutions = 0
        val reader = fetcher({ Stub(200, "should never be read") }) {
            resolutions++
            listOf(publicAddress)
        }
        val rejected = listOf(
            "ftp://example.org/file",
            "http://localhost/private",
            "https://example.local/private",
            "https://example.internal/private",
            "https://user:secret@example.org/path",
            "https://example.org:8443/path"
        )
        for (url in rejected) {
            val page = reader.fetch(url)
            assertFalse(url, page.success)
            assertEquals(url, "unsafe_url", page.failureReason)
        }
        assertEquals(0, resolutions)
    }

    @Test fun rejectsAnyPrivateDnsAnswerWithoutRequest() = runBlocking {
        var requests = 0
        val reader = fetcher({
            requests++
            Stub(200, "not allowed")
        }) { listOf(publicAddress, privateAddress) }
        val page = reader.fetch("https://example.org/data")
        assertFalse(page.success)
        assertEquals("non_public_address", page.failureReason)
        assertEquals(0, requests)
    }

    @Test fun rejectsEmptyDnsAndReportsResolverFailure() = runBlocking {
        val empty = fetcher({ Stub(200) }) { emptyList() }
        assertEquals("non_public_address", empty.fetch("https://example.org/").failureReason)
        val failed = fetcher({ Stub(200) }) { throw UnknownHostException("blocked") }
        assertEquals("dns_failed", failed.fetch("https://example.org/").failureReason)
    }

    @Test fun rejectsPrivateAndReservedAddressClasses() {
        for (address in listOf("0.0.0.0", "10.1.2.3", "127.0.0.1",
            "169.254.1.1", "192.168.1.1", "100.64.0.1",
            "198.18.0.1", "224.0.0.1", "::1", "fc00::1")) {
            assertTrue(address, SafePublicPageFetcher.isForbiddenAddress(InetAddress.getByName(address)))
        }
        assertFalse(SafePublicPageFetcher.isForbiddenAddress(publicAddress))
    }

    @Test fun readsPublicTextPageAndPreservesOriginalUrl() = runBlocking {
        val url = "https://example.org/story"
        val page = fetcher({ Stub(200, "verified source text") }).fetch(url)
        assertTrue(page.success)
        assertEquals(200, page.httpCode)
        assertEquals("verified source text", page.text)
        assertEquals(url, page.url)
        assertEquals(null, page.failureReason)
    }

    @Test fun followsPublicRedirectOnlyAfterRevalidatingHost() = runBlocking {
        val resolved = mutableListOf<String>()
        val reader = fetcher({ url ->
            if (url.contains("start.example.org")) Stub(302, location = "https://end.example.org/article")
            else Stub(200, "destination content", "text/plain")
        }) { host ->
            resolved.add(host)
            listOf(publicAddress)
        }
        val page = reader.fetch("https://start.example.org/go")
        assertTrue(page.success)
        assertEquals("destination content", page.text)
        assertEquals(listOf("start.example.org", "end.example.org"), resolved)
        assertEquals("https://start.example.org/go", page.url)
    }

    @Test fun blocksRedirectToLocalHostBeforeAnotherDnsLookup() = runBlocking {
        var resolutions = 0
        val reader = fetcher({ Stub(302, location = "http://localhost/admin") }) {
            resolutions++
            listOf(publicAddress)
        }
        val page = reader.fetch("https://example.org/go")
        assertFalse(page.success)
        assertEquals("unsafe_url", page.failureReason)
        assertEquals(1, resolutions)
    }

    @Test fun limitsRedirectsToThree() = runBlocking {
        var requests = 0
        val reader = fetcher({
            requests++
            Stub(302, location = "/redirect" + requests)
        })
        val page = reader.fetch("https://example.org/start")
        assertFalse(page.success)
        assertEquals("too_many_redirects", page.failureReason)
        assertEquals(4, requests)
    }

    @Test fun rejectsNonTextAndHttpErrors() = runBlocking {
        val binary = fetcher({ Stub(200, "binary", "application/pdf") })
            .fetch("https://example.org/document")
        assertFalse(binary.success)
        assertEquals("unsupported_content_type", binary.failureReason)
        val unavailable = fetcher({ Stub(503, "error") })
            .fetch("https://example.org/unavailable")
        assertFalse(unavailable.success)
        assertEquals(503, unavailable.httpCode)
        assertEquals("http_503", unavailable.failureReason)
    }

    @Test fun rejectsRedirectWithoutLocation() = runBlocking {
        val page = fetcher({ Stub(301) }).fetch("https://example.org/moved")
        assertFalse(page.success)
        assertEquals("redirect_without_location", page.failureReason)
    }

    @Test fun limitsResponseBodyToMaximumCharacters() = runBlocking {
        val page = fetcher({ Stub(200, "x".repeat(SafePublicPageFetcher.MAX_CHARS + 500)) })
            .fetch("https://example.org/long")
        assertTrue(page.success)
        assertEquals(SafePublicPageFetcher.MAX_CHARS, page.text.length)
    }

    @Test fun whitespaceOnlyBodyIsReportedEmpty() = runBlocking {
        val page = fetcher({ Stub(200, "   \n") }).fetch("https://example.org/empty")
        assertFalse(page.success)
        assertEquals("empty_body", page.failureReason)
    }

    @Test fun aPartialHttpPageNeverBecomesPublicSourceEvidence() = runBlocking {
        for (stub in listOf(Stub(206, "Clipped excerpt."), Stub(200, "Clipped excerpt.", contentRange = "bytes 20-34/180"))) {
            val page = fetcher({ stub }).fetch("https://example.org/partial")
            assertFalse(page.success)
            assertEquals("partial_http_response", page.failureReason)
            assertEquals("", page.text)
        }
    }
}
