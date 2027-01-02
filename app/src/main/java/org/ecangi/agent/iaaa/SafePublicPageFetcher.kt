package org.ecangi.agent.iaaa

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.ByteArrayOutputStream
import java.io.InputStream
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import java.net.InetAddress
import java.net.URI
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit

/**
 * Reads one public web page for research. Defences:
 * - only http/https, no credentials, no explicit ports, no local-looking hostnames;
 * - every resolved address must be public; the connection is pinned to those exact addresses
 *   (defeats DNS rebinding between the check and the connect);
 * - redirects are never followed by the client; each hop is re-validated, max 3;
 * - bounded body, only text and PDF; the page text is untrusted data.
 */
class SafePublicPageFetcher(
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .build(),
    private val resolver: (String) -> List<InetAddress> = { InetAddress.getAllByName(it).toList() }
) {
    /** The kinds of content it takes; a public register answers in its own. */
    internal var types: List<String> = TEXT_TYPES

    data class Page(
        val url: String,
        val success: Boolean,
        val httpCode: Int,
        val text: String,
        val failureReason: String? = null,
        val contentLength: Int = 0,
        val extractor: String = "jsoup",
        val truncated: Boolean = false,
        val contentHash: String? = null,
        /** C5.1: what the page declares about itself (PageMeta); empty for plain text. */
        val meta: Map<String, String> = emptyMap()
    )

    companion object {
        /** A technical size (about 400 pages), so that one page cannot fill the phone's memory. */
        const val MAX_CHARS = 1_000_000
        const val MAX_RESPONSE_BYTES = 8 * 1024 * 1024
        private const val MAX_PDF_BYTES = 20 * 1024 * 1024
        const val MAX_REDIRECTS = 3
        private val HOST_PATTERN = Regex("[A-Za-z0-9-]+(\\.[A-Za-z0-9-]+)+")
        internal val TEXT_TYPES = listOf("text/html", "text/plain", "application/xhtml", WebPdf.TYPE)

        /** True when the address is not a public unicast address. */
        fun isForbiddenAddress(address: InetAddress): Boolean {
            val local = address.isAnyLocalAddress || address.isLoopbackAddress || address.isLinkLocalAddress
            if (local || address.isSiteLocalAddress || address.isMulticastAddress) return true
            val b = address.address
            if (b.size == 4) return forbiddenV4(b)
            if (b.size == 16) return (b[0].toInt() and 254) == 252 // fc00::/7 unique-local
            return true
        }
    }

    suspend fun fetch(rawUrl: String): Page = withContext(Dispatchers.IO) {
        var current = rawUrl.trim()
        for (hop in 0..MAX_REDIRECTS) {
            val step = fetchOnce(current, rawUrl.trim())
            if (step.page != null) return@withContext step.page
            current = step.redirectTo ?: return@withContext fail(rawUrl, "redirect_without_target")
        }
        fail(rawUrl, "too_many_redirects")
    }

    private data class Hop(val page: Page?, val redirectTo: String?)

    private suspend fun fetchOnce(url: String, original: String): Hop {
        val uri = try { URI(url) } catch (_: Exception) {
            return Hop(fail(original, "invalid_url"), null)
        }
        val host = uri.host
        val scheme = uri.scheme?.lowercase()
        val publicScheme = scheme == "https" || scheme == "http"
        val plainAuthority = uri.userInfo == null && uri.port == -1
        if (host == null || !publicScheme || !plainAuthority || !publicHostname(host)) {
            return Hop(fail(original, "unsafe_url"), null)
        }
        val addresses = try { resolver(host) } catch (_: Exception) {
            return Hop(fail(original, "dns_failed"), null)
        }
        if (addresses.isEmpty() || addresses.any(::isForbiddenAddress)) {
            return Hop(fail(original, "non_public_address"), null)
        }
        val pinned = client.newBuilder().dns(object : Dns {
            override fun lookup(hostname: String): List<InetAddress> =
                if (hostname.equals(host, true)) addresses else throw UnknownHostException(hostname)
        }).build()
        val request = Request.Builder().url(url).get()
            .header("User-Agent", "IgnacioAI/1.0 (research reader)")
            .header("Accept", types.joinToString(","))
            .header("Accept-Encoding", "identity")
            .build()
        return try {
            pinned.awaitCancellable(request) { response ->
                decodeHop(response, uri, original)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Hop(fail(original, e.javaClass.simpleName.take(80)), null)
        }
    }

    private fun publicHostname(host: String): Boolean =
        HOST_PATTERN.matches(host) && listOf(".local", ".internal", ".localhost").none { host.endsWith(it, true) }

    private fun decodeHop(response: okhttp3.Response, uri: URI, original: String): Hop {
        val code = response.code
        if (code in 300..399) {
            val location = response.header("Location")
            return if (location == null) Hop(fail(original, "redirect_without_location"), null)
            else Hop(null, uri.resolve(location).toString())
        }
        val type = response.header("Content-Type").orEmpty().lowercase()
        return when {
            code !in 200..299 -> Hop(fail(original, "http_$code", code), null)
            types.none { type.startsWith(it) } -> Hop(fail(original, "unsupported_content_type"), null)
            else -> decodePage(response, original, type)
        }
    }

    private fun decodePage(response: okhttp3.Response, original: String, type: String): Hop {
        val code = response.code
        val body = response.body
        val pdf = type.startsWith(WebPdf.TYPE)
        val most = if (pdf) MAX_PDF_BYTES else MAX_RESPONSE_BYTES
        val bytes = when {
            body == null -> ByteArray(0)
            body.contentLength() > most -> null
            else -> readAtMost(body.byteStream(), most)
        }
        if (bytes == null) return Hop(fail(original, "response_too_large", code), null)
        val words = if (pdf) WebPdf.text(bytes) ?: return Hop(fail(original, "unreadable_pdf", code), null) else null
        val charset = type.toMediaTypeOrNull()?.charset(Charsets.UTF_8) ?: Charsets.UTF_8
        val extracted = HtmlTextExtractor.extract(
            words ?: String(bytes, charset),
            type.startsWith("text/html") || type.startsWith("application/xhtml")
        )
        return Hop(Page(
            original, extracted.text.isNotBlank(), code, extracted.text,
            if (extracted.text.isBlank()) "empty_body" else null,
            extracted.contentLength, if (pdf) "pdf" else "jsoup", extracted.truncated, extracted.contentHash,
                extracted.meta
        ), null)
    }

    /** Read at most [most] into memory; a further byte rejects the entire response. */
    private fun readAtMost(source: InputStream, most: Int): ByteArray? = source.use { input ->
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            if (read == 0) continue
            if (output.size() + read > most) return@use null
            output.write(buffer, 0, read)
        }
        output.toByteArray()
    }

    private fun fail(url: String, reason: String, code: Int = -1) =
        Page(url, false, code, "", reason)
}

private fun forbiddenV4(b: ByteArray): Boolean {
    val a = b[0].toInt() and 255
    val c = b[1].toInt() and 255
    return a !in 1..223 || a == 10 || a == 127 || a == 0 ||
        (a == 100 && c in 64..127) || (a == 169 && c == 254) ||
        (a == 192 && c == 0) || (a == 198 && c in 18..19)
}
