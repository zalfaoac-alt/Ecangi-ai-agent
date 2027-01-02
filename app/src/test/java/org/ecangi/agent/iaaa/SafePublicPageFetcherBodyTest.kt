package org.ecangi.agent.iaaa

import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import okio.BufferedSource
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.net.InetAddress

class SafePublicPageFetcherBodyTest {
    @get:Rule val temporary = TemporaryFolder()
    private val publicAddress = InetAddress.getByAddress(byteArrayOf(8, 8, 8, 8))
    private val url = "https://example.org/story"

    private fun fetcher(body: ResponseBody, type: String = "text/html"): SafePublicPageFetcher {
        val client = OkHttpClient.Builder().addInterceptor(Interceptor { chain ->
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(200).message("stub").header("Content-Type", type)
                .body(body).build()
        }).build()
        return SafePublicPageFetcher(client) { listOf(publicAddress) }
    }

    @Test fun readsArticleFollowingLargeHeadThroughHttpFetcher() = runBlocking {
        val oversizedHead = "<script>const config='" + "x".repeat(35_000) + "';</script>"
        val html = "<html><head>$oversizedHead</head><body><article><p>Final article body is " +
            "present</p></article></body></html>"
        val page = fetcher(html.toResponseBody("text/html".toMediaType())).fetch(url)
        assertTrue(page.success)
        assertEquals("Final article body is present", page.text)
        assertEquals(page.text.length, page.contentLength)
        assertFalse(page.truncated)
    }

    @Test fun rejectsUnknownLengthResponseLargerThanTwoMiB() = runBlocking {
        val body = object : ResponseBody() {
            private val content = Buffer().writeUtf8("x".repeat(SafePublicPageFetcher.MAX_RESPONSE_BYTES + 1))
            override fun contentType(): MediaType? = "text/html".toMediaType()
            override fun contentLength(): Long = -1L
            override fun source(): BufferedSource = content
        }
        val page = fetcher(body).fetch(url)
        assertFalse(page.success)
        assertEquals("response_too_large", page.failureReason)
        assertEquals("", page.text)
        assertEquals(200, page.httpCode)
    }

    @Test fun rejectsKnownLengthResponseLargerThanTwoMiB() = runBlocking {
        val body = "x".repeat(SafePublicPageFetcher.MAX_RESPONSE_BYTES + 1)
            .toResponseBody("text/html".toMediaType())
        val page = fetcher(body).fetch(url)
        assertFalse(page.success)
        assertEquals("response_too_large", page.failureReason)
    }

    @Test fun structuredToolOutputIncludesExtractorAndTruncation() = runBlocking {
        val content = "A".repeat(SafePublicPageFetcher.MAX_CHARS + 125)
        val html = "<article><p>$content</p></article>"
        val tool = ReadWebPageNativeTool(SourceLedger(temporary.root),
            fetcher(html.toResponseBody("text/html".toMediaType())))
        val output = JSONObject(tool.execute(JSONObject().put("url", url)))
        assertTrue(output.getBoolean("success"))
        assertEquals("jsoup", output.getString("extractor"))
        assertEquals(1_000_125, output.getInt("contentLength"))
        assertEquals(1_000_000, output.getString("text").length)
        assertTrue(output.getBoolean("truncated"))
        assertTrue(output.isNull("failureReason"))
    }

    @Test fun structuredTooLargeFailureHasRequestedReason() = runBlocking {
        val big = "x".repeat(SafePublicPageFetcher.MAX_RESPONSE_BYTES + 1)
        val tool = ReadWebPageNativeTool(SourceLedger(temporary.root),
            fetcher(big.toResponseBody("text/html".toMediaType())))
        val output = JSONObject(tool.execute(JSONObject().put("url", url)))
        assertFalse(output.getBoolean("success"))
        assertEquals("response_too_large", output.getString("failureReason"))
        assertEquals("jsoup", output.getString("extractor"))
        assertEquals(0, output.getInt("contentLength"))
        assertFalse(output.getBoolean("truncated"))
    }

    @Test fun readsThreeMiBHtmlWithArticleFollowingLargeHead() = runBlocking {
        val prefix = "<html><head><script>"
        val suffix = "</script></head><body><article><p>Article after three MiB head</p></article></body></html>"
        val size = 3 * 1024 * 1024
        val html = prefix + "x".repeat(size - prefix.length - suffix.length) + suffix
        assertEquals(size, html.toByteArray(Charsets.UTF_8).size)
        val page = fetcher(html.toResponseBody("text/html".toMediaType())).fetch(url)
        assertTrue(page.success)
        assertEquals("Article after three MiB head", page.text)
        assertEquals(page.text.length, page.contentLength)
        assertFalse(page.truncated)
    }

    @Test fun rejectsNineMiBHtmlWithResponseTooLarge() = runBlocking {
        val html = "x".repeat(9 * 1024 * 1024)
        val page = fetcher(html.toResponseBody("text/html".toMediaType())).fetch(url)
        assertFalse(page.success)
        assertEquals("response_too_large", page.failureReason)
        assertEquals(200, page.httpCode)
        assertEquals("", page.text)
    }
}
