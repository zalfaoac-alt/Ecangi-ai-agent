package org.ecangi.agent.iaaa

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.Reader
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
 * - bounded body, only text content types; the page text is untrusted data.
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
    data class Page(val url: String, val success: Boolean, val httpCode: Int,
                    val text: String, val failureReason: String? = null)

    companion object {
        const val MAX_CHARS = 24_000
        const val MAX_REDIRECTS = 3
        private val HOST_PATTERN = Regex("[A-Za-z0-9-]+(\\.[A-Za-z0-9-]+)+")
        private val TEXT_TYPES = listOf("text/html", "text/plain", "application/xhtml")

        /** True when the address is not a public unicast address. */
        fun isForbiddenAddress(address: InetAddress): Boolean {
            if (address.isAnyLocalAddress || address.isLoopbackAddress ||
                address.isLinkLocalAddress || address.isSiteLocalAddress ||
                address.isMulticastAddress) return true
            val b = address.address
            if (b.size == 4) {
                val a = b[0].toInt() and 255
                val c = b[1].toInt() and 255
                return a !in 1..223 || a == 10 || a == 127 || a == 0 ||
                    (a == 100 && c in 64..127) || (a == 169 && c == 254) ||
                    (a == 192 && c == 0) || (a == 198 && c in 18..19)
            }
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

    private fun fetchOnce(url: String, original: String): Hop {
        val uri = try { URI(url) } catch (_: Exception) {
            return Hop(fail(original, "invalid_url"), null)
        }
        val host = uri.host
        val scheme = uri.scheme?.lowercase()
        if (host == null || (scheme != "https" && scheme != "http") ||
            uri.userInfo != null || uri.port != -1 || !HOST_PATTERN.matches(host) ||
            listOf(".local", ".internal", ".localhost").any { host.endsWith(it, true) }) {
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
            .header("Accept", "text/html,text/plain")
            .header("Accept-Encoding", "identity")
            .build()
        return try {
            pinned.newCall(request).execute().use { response ->
                val code = response.code
                if (code in 300..399) {
                    val location = response.header("Location")
                        ?: return@use Hop(fail(original, "redirect_without_location"), null)
                    return@use Hop(null, uri.resolve(location).toString())
                }
                val type = response.header("Content-Type").orEmpty().lowercase()
                if (code !in 200..299) return@use Hop(fail(original, "http_$code", code), null)
                if (TEXT_TYPES.none { type.startsWith(it) })
                    return@use Hop(fail(original, "unsupported_content_type"), null)
                val body = response.body?.charStream()?.let(::readBounded).orEmpty()
                Hop(Page(original, body.isNotBlank(), code, body,
                    if (body.isBlank()) "empty_body" else null), null)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Hop(fail(original, e.javaClass.simpleName.take(80)), null)
        }
    }

    private fun readBounded(reader: Reader): String = reader.use { source ->
        val out = StringBuilder()
        val buf = CharArray(2048)
        while (out.length < MAX_CHARS) {
            val n = source.read(buf, 0, minOf(buf.size, MAX_CHARS - out.length))
            if (n <= 0) break
            out.append(buf, 0, n)
        }
        out.toString()
    }

    private fun fail(url: String, reason: String, code: Int = -1) =
        Page(url, false, code, "", reason)
}
