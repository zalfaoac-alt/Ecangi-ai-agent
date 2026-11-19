package com.ecangi.agent.network

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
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

    private val resilient = ResilientNetworkClient(connectTimeoutMs = CONNECT_TIMEOUT_MS,
        readTimeoutMs = READ_TIMEOUT_MS, maxRetries = 1, maxBodyChars = MAX_CONTENT_CHARS)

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
                // A 2xx HTML challenge or homepage is not a successful search API result.
                val validJson = jsonOutcome.success && runCatching {
                    org.json.JSONObject(jsonOutcome.content).optJSONArray("results") != null
                }.getOrDefault(false)
                if (validJson) return@withContext jsonOutcome

                lastError = if (jsonOutcome.success)
                    jsonOutcome.copy(success = false, failureReason = "NOT_SEARXNG_JSON_RESULTS")
                else jsonOutcome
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

    /** Public-host validation occurs before every bounded request. */
    private suspend fun performHttpGet(rawUrl: String): SearXngFetchResult {
        val url = try {
            val parsed = URL(rawUrl)
            val uri = parsed.toURI()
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
            parsed
        } catch (e: kotlinx.coroutines.CancellationException) { throw e }
          catch (e: Exception) {
            return SearXngFetchResult(rawUrl, false, -1, "",
                NetworkDiagnostics.diagnostic(NetworkDiagnostics.category(e), -1))
        }
        val outcome = resilient.get(url.toString(), mapOf(
            "Accept" to "application/json,text/html,text/plain"
        ))
        return SearXngFetchResult(rawUrl, outcome.ok && outcome.body.isNotBlank(),
            outcome.statusCode, outcome.body,
            if (outcome.ok && outcome.body.isNotBlank()) null else outcome.diagnosticMessage)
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
