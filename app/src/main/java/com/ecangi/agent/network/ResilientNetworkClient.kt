package com.ecangi.agent.network

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.IOException
import java.io.InputStreamReader
import java.net.ConnectException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException
import javax.net.ssl.SSLException

enum class NetworkErrorCategory {
    NONE,
    DNS_UNREACHABLE,
    CONNECTION_REFUSED_OR_DROPPED,
    TIMEOUT,
    TLS_ERROR,
    HTTP_CLIENT_OR_SERVER_ERROR,
    IO_STREAM_ERROR
}

data class ResilientHttpResponse(
    val ok: Boolean,
    val statusCode: Int,
    val body: String,
    val errorCategory: NetworkErrorCategory,
    val diagnosticMessage: String,
    val attemptsMade: Int
)

/** Transport errors are classified without leaking request headers, payloads or secrets. */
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
        NetworkErrorCategory.DNS_UNREACHABLE -> "DNS_LOOKUP_FAILED: check DNS and internet access"
        NetworkErrorCategory.CONNECTION_REFUSED_OR_DROPPED -> "CONNECTION_FAILED: server refused or dropped the connection"
        NetworkErrorCategory.TIMEOUT -> "NETWORK_TIMEOUT: endpoint did not respond within the configured timeout"
        NetworkErrorCategory.TLS_ERROR -> "TLS_HANDSHAKE_FAILED: secure connection could not be established"
        NetworkErrorCategory.HTTP_CLIENT_OR_SERVER_ERROR -> when (code) {
            400 -> "HTTP_400: provider rejected request parameters"
            401 -> "HTTP_401: provider API credentials rejected"
            403 -> "HTTP_403: access denied by provider"
            404 -> "HTTP_404: endpoint or model not found"
            408 -> "HTTP_408: upstream request timeout"
            429 -> "HTTP_429: provider quota or rate limit reached"
            in 500..599 -> "HTTP_$code: provider server temporarily unavailable"
            else -> "HTTP_$code: remote endpoint returned an error"
        }
        NetworkErrorCategory.IO_STREAM_ERROR -> "NETWORK_IO_ERROR: connection or response stream failed"
    }
}

/**
 * Bounded HTTP GET/JSON POST transport. GET transient failures are retried using backoff.
 * A POST is NEVER automatically retried unless the caller expressly opts in using
 * allowPostRetries; LLM inference calls can be metered and are not idempotent.
 * HTTPS should be used for API calls; HTTP is supported for public-page fetches.
 * Public-page tools must additionally apply their scoped URL/host policy.
 */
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

    suspend fun get(urlString: String, headers: Map<String, String> = emptyMap()): ResilientHttpResponse =
        executeRequest(urlString, "GET", null, headers)

    suspend fun postJson(
        urlString: String,
        jsonPayload: String,
        headers: Map<String, String> = emptyMap()
    ): ResilientHttpResponse = executeRequest(urlString, "POST", jsonPayload, headers)

    private suspend fun executeRequest(
        urlString: String,
        method: String,
        jsonPayload: String?,
        headers: Map<String, String>
    ): ResilientHttpResponse = withContext(Dispatchers.IO) {
        val url = try {
            val parsed = URL(urlString)
            require(parsed.protocol == "https" || parsed.protocol == "http")
            require(parsed.toURI().userInfo == null && parsed.host.isNotBlank())
            parsed
        } catch (_: Exception) {
            return@withContext ResilientHttpResponse(false, -1, "",
                NetworkErrorCategory.IO_STREAM_ERROR, "INVALID_REQUEST_URL", 0)
        }
        val retryCount = if (method == "GET" || allowPostRetries) maxRetries else 0
        var last = ResilientHttpResponse(false, -1, "", NetworkErrorCategory.IO_STREAM_ERROR,
            "NETWORK_REQUEST_NOT_STARTED", 0)
        for (index in 0..retryCount) {
            val attempt = index + 1
            var conn: HttpURLConnection? = null
            try {
                conn = (url.openConnection() as HttpURLConnection).apply {
                    requestMethod = method
                    connectTimeout = connectTimeoutMs
                    readTimeout = readTimeoutMs
                    instanceFollowRedirects = false
                    doInput = true
                    setRequestProperty("User-Agent", "IgnacioAI-Android/7.1.2")
                    setRequestProperty("Accept-Encoding", "identity")
                    headers.forEach { (key, value) -> setRequestProperty(key, value) }
                }
                if (method == "POST" && jsonPayload != null) {
                    conn.doOutput = true
                    if (headers.keys.none { it.equals("Content-Type", ignoreCase = true) }) {
                        conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                    }
                    conn.outputStream.use { stream ->
                        stream.write(jsonPayload.toByteArray(Charsets.UTF_8))
                        stream.flush()
                    }
                }
                val code = conn.responseCode
                val resultBody = (if (code in 200..299) conn.inputStream else conn.errorStream)
                    ?.use { input ->
                        BufferedReader(InputStreamReader(input, Charsets.UTF_8)).use { reader ->
                            val out = StringBuilder()
                            val buffer = CharArray(2048)
                            while (out.length < maxBodyChars) {
                                val n = reader.read(buffer, 0, minOf(buffer.size, maxBodyChars - out.length))
                                if (n < 0) break
                                if (n == 0) continue
                                out.append(buffer, 0, n)
                            }
                            out.toString()
                        }
                    }.orEmpty()
                val ok = code in 200..299
                val kind = if (ok) NetworkErrorCategory.NONE
                    else NetworkErrorCategory.HTTP_CLIENT_OR_SERVER_ERROR
                last = ResilientHttpResponse(ok, code, resultBody, kind,
                    NetworkDiagnostics.diagnostic(kind, code), attempt)
                if (ok || !NetworkDiagnostics.shouldRetry(code) || index == retryCount) break
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val kind = NetworkDiagnostics.category(e)
                last = ResilientHttpResponse(false, -1, "", kind,
                    NetworkDiagnostics.diagnostic(kind, -1), attempt)
                if (index == retryCount || kind == NetworkErrorCategory.TLS_ERROR) break
            } finally {
                conn?.disconnect()
            }
            if (index < retryCount) delay(baseBackoffMs * (1L shl index.coerceAtMost(5)))
        }
        last
    }
}
