package com.ecangi.agent.network

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.Dns
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.net.ConnectException
import java.net.InetAddress
import java.net.SocketTimeoutException
import java.net.URI
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException

enum class NetworkErrorCategory {
    NONE, DNS_UNREACHABLE, CONNECTION_REFUSED_OR_DROPPED, TIMEOUT, TLS_ERROR,
    HTTP_CLIENT_OR_SERVER_ERROR, IO_STREAM_ERROR
}

data class ResilientHttpResponse(
    val ok: Boolean, val statusCode: Int, val body: String,
    val errorCategory: NetworkErrorCategory, val diagnosticMessage: String,
    val attemptsMade: Int
)

object NetworkDiagnostics {
    fun category(error: Throwable): NetworkErrorCategory = when (error) {
        is UnknownHostException -> NetworkErrorCategory.DNS_UNREACHABLE
        is ConnectException -> NetworkErrorCategory.CONNECTION_REFUSED_OR_DROPPED
        is SocketTimeoutException -> NetworkErrorCategory.TIMEOUT
        is SSLException -> NetworkErrorCategory.TLS_ERROR
        else -> NetworkErrorCategory.IO_STREAM_ERROR
    }
    fun shouldRetry(code: Int): Boolean = code == 408 || code == 429 || code in 500..599
    fun diagnostic(category: NetworkErrorCategory, code: Int): String = when (category) {
        NetworkErrorCategory.NONE -> "OK"
        NetworkErrorCategory.DNS_UNREACHABLE -> "DNS_LOOKUP_FAILED"
        NetworkErrorCategory.CONNECTION_REFUSED_OR_DROPPED -> "CONNECTION_DROPPED"
        NetworkErrorCategory.TIMEOUT -> "NETWORK_TIMEOUT"
        NetworkErrorCategory.TLS_ERROR -> "TLS_HANDSHAKE_FAILED"
        NetworkErrorCategory.HTTP_CLIENT_OR_SERVER_ERROR -> when (code) {
            400 -> "HTTP_400: invalid request"
            401 -> "HTTP_401: invalid API credentials"
            403 -> "HTTP_403: provider denied access"
            404 -> "HTTP_404: endpoint or model unavailable"
            408 -> "HTTP_408: upstream timeout"
            429 -> "HTTP_429: quota or rate limit reached"
            in 500..599 -> "HTTP_$code: upstream temporarily unavailable"
            else -> "HTTP_$code: upstream returned an error"
        }
        NetworkErrorCategory.IO_STREAM_ERROR -> "NETWORK_IO_ERROR"
    }
}

/**
 * Public-address allowlist verified by OkHttp's own connection resolver.
 * Unlike a preflight InetAddress.getAllByName followed by HttpURLConnection,
 * this resolver is also used at connect time, avoiding DNS rebinding TOCTOU.
 * TLS hostname verification stays with OkHttp; redirects are disabled.
 */
object PublicEndpointDns : Dns {
    override fun lookup(hostname: String): List<InetAddress> {
        val resolved = Dns.SYSTEM.lookup(hostname)
        val accepted = resolved.filter(::isPublic)
        if (accepted.isEmpty() || accepted.size != resolved.size)
            throw UnknownHostException("Non-public or mixed-address DNS response")
        return accepted
    }

    fun isPublic(address: InetAddress): Boolean {
        if (address.isAnyLocalAddress || address.isLoopbackAddress ||
            address.isLinkLocalAddress || address.isSiteLocalAddress ||
            address.isMulticastAddress) return false
        val bytes = address.address
        if (bytes.size == 4) {
            val a = bytes[0].toInt() and 255
            val b = bytes[1].toInt() and 255
            return a in 1..223 && a !in listOf(10, 127) &&
                !(a == 100 && b in 64..127) && !(a == 169 && b == 254) &&
                !(a == 192 && b == 0) && !(a == 198 && b in 18..19)
        }
        if (bytes.size == 16) {
            // IPv6 unique local fc00::/7 and mapped/private forms are not public.
            val first = bytes[0].toInt() and 255
            if (first and 254 == 252 || first == 0 || first == 255) return false
            return true
        }
        return false
    }
}

/** Retries read-only requests; metered POSTs are non-idempotent unless opted in. */
class ResilientNetworkClient(
    private val connectTimeoutMs: Int = 8000,
    private val readTimeoutMs: Int = 35000,
    private val maxRetries: Int = 2,
    private val baseBackoffMs: Long = 600L,
    private val maxBodyChars: Int = 64000,
    private val allowPostRetries: Boolean = false
) {
    init {
        require(connectTimeoutMs in 1000..120000)
        require(readTimeoutMs in 1000..120000)
        require(maxRetries in 0..5)
        require(baseBackoffMs in 0..10000)
        require(maxBodyChars in 1..2_000_000)
    }
    private val client: OkHttpClient = OkHttpClient.Builder()
        .dns(PublicEndpointDns)
        .followRedirects(false).followSslRedirects(false)
        .connectTimeout(connectTimeoutMs.toLong(), TimeUnit.MILLISECONDS)
        .readTimeout(readTimeoutMs.toLong(), TimeUnit.MILLISECONDS)
        .callTimeout((connectTimeoutMs.toLong() + readTimeoutMs + 5000L), TimeUnit.MILLISECONDS)
        .build()

    suspend fun get(urlString: String, headers: Map<String, String> = emptyMap()): ResilientHttpResponse =
        executeRequest(urlString, "GET", null, headers)

    suspend fun postJson(urlString: String, jsonPayload: String,
                         headers: Map<String, String> = emptyMap()): ResilientHttpResponse =
        executeRequest(urlString, "POST", jsonPayload, headers)

    private suspend fun executeRequest(urlString: String, method: String, payload: String?,
                                       headers: Map<String, String>): ResilientHttpResponse =
        withContext(Dispatchers.IO) {
            val validUrl = runCatching {
                val uri = URI(urlString)
                require(uri.scheme in listOf("https", "http") && uri.userInfo == null &&
                    uri.port == -1 && uri.host != null &&
                    uri.host.matches(Regex("[A-Za-z0-9-]+(\\.[A-Za-z0-9-]+)+")))
                urlString
            }.getOrNull() ?: return@withContext ResilientHttpResponse(false, -1, "",
                NetworkErrorCategory.IO_STREAM_ERROR, "INVALID_REQUEST_URL", 0)
            val retries = if (method == "GET" || allowPostRetries) maxRetries else 0
            var last = ResilientHttpResponse(false, -1, "",
                NetworkErrorCategory.IO_STREAM_ERROR, "NOT_STARTED", 0)
            for (i in 0..retries) {
                try {
                    val request = Request.Builder().url(validUrl)
                        .header("User-Agent", "IgnacioAI-Android/7.1.3")
                        .header("Accept-Encoding", "identity").apply {
                            headers.forEach { (key, value) -> header(key, value) }
                        }.run {
                            if (method == "POST") post((payload ?: "")
                                .toRequestBody("application/json; charset=UTF-8".toMediaType()))
                            else get()
                            build()
                        }
                    client.newCall(request).execute().use { response ->
                        val code = response.code
                        val body = response.body?.charStream()?.use { reader ->
                            val out = StringBuilder()
                            val buffer = CharArray(2048)
                            while (out.length < maxBodyChars) {
                                val len = reader.read(buffer, 0,
                                    minOf(buffer.size, maxBodyChars - out.length))
                                if (len < 0) break
                                if (len > 0) out.append(buffer, 0, len)
                            }
                            out.toString()
                        }.orEmpty()
                        val ok = code in 200..299
                        val cat = if (ok) NetworkErrorCategory.NONE
                            else NetworkErrorCategory.HTTP_CLIENT_OR_SERVER_ERROR
                        last = ResilientHttpResponse(ok, code, body, cat,
                            NetworkDiagnostics.diagnostic(cat, code), i + 1)
                        if (ok || !NetworkDiagnostics.shouldRetry(code) || i == retries)
                            return@withContext last
                    }
                } catch (e: CancellationException) { throw e }
                  catch (e: Exception) {
                    val cat = NetworkDiagnostics.category(e)
                    last = ResilientHttpResponse(false, -1, "", cat,
                        NetworkDiagnostics.diagnostic(cat, -1), i + 1)
                    if (cat == NetworkErrorCategory.TLS_ERROR || i == retries)
                        return@withContext last
                }
                delay(baseBackoffMs * (1L shl i.coerceAtMost(5)))
            }
            last
        }
}
