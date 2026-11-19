package com.ecangi.agent.network

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

data class SearXngNodeStatus(
    val instanceUrl: String,
    val available: Boolean,
    val httpCode: Int,
    val latencyMs: Long
)

data class SearXngFetchResult(
    val sourceUrl: String,
    val success: Boolean,
    val httpCode: Int,
    val content: String,
    val failureReason: String? = null
)

class SearXngFailoverEngine(
    userConfiguredSearxngUrl: String? = null,
    extraInstances: List<String> = emptyList()
) {

    companion object {
        val DEFAULT_STRONG_SEARXNG_INSTANCES: List<String> = listOf(
            "https://search.sapti.me",
            "https://searx.be",
            "https://paulgo.io",
            "https://search.ononoki.org",
            "https://priv.au"
        )

        private const val CONNECT_TIMEOUT_MS = 6000
        private const val READ_TIMEOUT_MS = 8000
        private const val MAX_CONTENT_CHARS = 24000
    }

    private val instancePool: List<String> = buildList {
        val custom = userConfiguredSearxngUrl?.trim()?.removeSuffix("/")
        if (!custom.isNullOrEmpty() && !custom.contains("example.org", ignoreCase = true)) {
            add(custom)
        }
        DEFAULT_STRONG_SEARXNG_INSTANCES.forEach { base ->
            val clean = base.removeSuffix("/")
            if (!contains(clean)) add(clean)
        }
        extraInstances.forEach { extra ->
            val clean = extra.trim().removeSuffix("/")
            if (clean.isNotEmpty() && !contains(clean)) add(clean)
        }
    }

    @Volatile
    private var currentIndex: Int = 0

    fun getActiveSearxngUrl(): String {
        if (instancePool.isEmpty()) return DEFAULT_STRONG_SEARXNG_INSTANCES.first()
        return instancePool[currentIndex.mod(instancePool.size)]
    }

    fun rotateInstance(): String {
        if (instancePool.size > 1) {
            currentIndex = (currentIndex + 1) % instancePool.size
        }
        return getActiveSearxngUrl()
    }

    suspend fun search(query: String, maxRetries: Int = 4): SearXngFetchResult =
        withContext(Dispatchers.IO) {
            val cleanQuery = query.trim()
            if (cleanQuery.isEmpty()) {
                return@withContext SearXngFetchResult(
                    sourceUrl = getActiveSearxngUrl(),
                    success = false,
                    httpCode = -1,
                    content = "",
                    failureReason = "empty_query"
                )
            }
            val encoded = URLEncoder.encode(cleanQuery, "UTF-8")
            val attempts = minOf(maxRetries.coerceAtLeast(1), instancePool.size.coerceAtLeast(1))
            var lastError = SearXngFetchResult(
                sourceUrl = getActiveSearxngUrl(),
                success = false,
                httpCode = -1,
                content = "",
                failureReason = "all_searxng_instances_unavailable"
            )

            repeat(attempts) {
                val base = getActiveSearxngUrl()
                val jsonOutcome = performHttpGet("$base/search?q=$encoded&format=json")
                if (jsonOutcome.success && jsonOutcome.content.isNotBlank()) {
                    return@withContext jsonOutcome
                }

                val htmlOutcome = performHttpGet("$base/search?q=$encoded")
                if (htmlOutcome.success && htmlOutcome.content.isNotBlank()) {
                    return@withContext htmlOutcome
                }

                lastError = htmlOutcome
                rotateInstance()
            }

            lastError
        }

    suspend fun fetchRawPage(pageUrl: String): SearXngFetchResult =
        withContext(Dispatchers.IO) {
            val cleanUrl = pageUrl.trim()
            if (!cleanUrl.startsWith("https://", ignoreCase = true) && !cleanUrl.startsWith("http://", ignoreCase = true)) {
                return@withContext SearXngFetchResult(
                    sourceUrl = cleanUrl,
                    success = false,
                    httpCode = -1,
                    content = "",
                    failureReason = "invalid_url_scheme"
                )
            }
            performHttpGet(cleanUrl)
        }

    suspend fun checkInstancesHealth(): List<SearXngNodeStatus> =
        withContext(Dispatchers.IO) {
            instancePool.distinct().take(12).map { base ->
                val started = System.nanoTime()
                val result = performHttpGet(base + "/")
                SearXngNodeStatus(
                    instanceUrl = base,
                    available = result.success,
                    httpCode = result.httpCode,
                    latencyMs = (System.nanoTime() - started) / 1_000_000L
                )
            }
        }

    /**
     * Complete missing source-tail implementation. Neither website uptime nor
     * a 2xx HTML response certifies that the SearXNG JSON API is available.
     * Enforce finite timeouts, bounded content and no redirects. The owner may
     * add public HTTPS instances; internal / local destinations are rejected.
     */
    private fun performHttpGet(rawUrl: String): SearXngFetchResult {
        var connection: HttpURLConnection? = null
        return try {
            val url = URL(rawUrl)
            val uri = url.toURI()
            val host = uri.host ?: throw IllegalArgumentException("missing_host")
            if (uri.scheme !in setOf("https", "http") ||
                uri.userInfo != null || uri.port != -1 ||
                !host.matches(Regex("[A-Za-z0-9-]+(\\.[A-Za-z0-9-]+)+")) ||
                host.endsWith(".local", true) || host.endsWith(".internal", true) ||
                host.endsWith(".localhost", true) ||
                host.lowercase().endsWith(".example.org")) {
                return SearXngFetchResult(rawUrl, false, -1, "", "unsafe_url")
            }
            val addresses = java.net.InetAddress.getAllByName(host)
            if (addresses.isEmpty() || addresses.any(::isForbiddenAddress)) {
                return SearXngFetchResult(rawUrl, false, -1, "", "non_public_address")
            }
            connection = (url.openConnection() as HttpURLConnection).apply {
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                instanceFollowRedirects = false
                requestMethod = "GET"
                setRequestProperty("User-Agent", "IgnacioAI/7.1 (Android research)")
                setRequestProperty("Accept", "application/json,text/html,text/plain")
                setRequestProperty("Accept-Encoding", "identity")
            }
            val code = connection.responseCode
            val body = (if (code in 200..299) connection.inputStream else connection.errorStream)
                ?.let { stream ->
                    BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).use { reader ->
                        val output = StringBuilder()
                        val buffer = CharArray(2048)
                        while (output.length < MAX_CONTENT_CHARS) {
                            val read = reader.read(buffer, 0,
                                minOf(buffer.size, MAX_CONTENT_CHARS - output.length))
                            if (read <= 0) break
                            output.append(buffer, 0, read)
                        }
                        output.toString()
                    }
                }.orEmpty()
            val success = code in 200..299 && body.isNotBlank()
            SearXngFetchResult(rawUrl, success, code, body,
                if (success) null else "http_$code")
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            SearXngFetchResult(rawUrl, false, -1, "",
                e.javaClass.simpleName.take(80))
        } finally {
            connection?.disconnect()
        }
    }

    private fun isForbiddenAddress(address: java.net.InetAddress): Boolean {
        if (address.isAnyLocalAddress || address.isLoopbackAddress ||
            address.isLinkLocalAddress || address.isSiteLocalAddress ||
            address.isMulticastAddress) return true
        val bytes = address.address
        if (bytes.size == 4) {
            val a = bytes[0].toInt() and 255
            val b = bytes[1].toInt() and 255
            return a !in 1..223 || a in listOf(0, 10, 127) ||
                (a == 100 && b in 64..127) || (a == 169 && b == 254) ||
                (a == 192 && b == 0) || (a == 198 && b in 18..19)
        }
        // Exclude IPv6 Unique Local addresses (fc00::/7).
        if (bytes.size == 16) return (bytes[0].toInt() and 254) == 252
        return true
    }
}
