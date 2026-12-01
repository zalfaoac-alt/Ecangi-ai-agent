package org.ecangi.agent.iaaa.network

import java.net.HttpURLConnection
import java.net.URL
import okhttp3.Interceptor

/**
 * Every outbound request from the phone is opened through here, so the owner can see where data went.
 * The ledger keeps host, purpose, size and time only. Paths, query strings and bodies are never stored.
 * Not yet wired to the call sites: that migration is a separate, reviewed step.
 */
object OutboundGateway {
    data class Entry(val host: String, val purpose: String, val bytes: Long, val at: Long)

    const val MAX_ENTRIES = 500
    private val ledger = ArrayDeque<Entry>()

    /** Host only, lowercase. "https://api.x.com/v1/a?key=1" → "api.x.com". */
    fun hostOf(url: String): String = URL(url).host.lowercase()

    @Synchronized fun record(url: String, purpose: String, bytes: Long, now: Long = System.currentTimeMillis()): Entry {
        require(purpose.isNotBlank()) { "purpose required" }
        require(bytes >= 0) { "size cannot be negative" }
        val entry = Entry(hostOf(url), purpose, bytes, now)
        ledger.addLast(entry)
        while (ledger.size > MAX_ENTRIES) ledger.removeFirst()
        return entry
    }

    @Synchronized fun entries(): List<Entry> = ledger.toList()

    /** Records the request, then opens the connection. */
    fun open(url: String, purpose: String, bodyBytes: Long = 0): HttpURLConnection {
        record(url, purpose, bodyBytes)
        return URL(url).openConnection() as HttpURLConnection
    }

    /** OkHttp interceptor for the app's clients: records the call, never blocks or changes it. */
    fun interceptor(purpose: String): Interceptor = Interceptor { chain ->
        val request = chain.request()
        runCatching { record(request.url.toString(), purpose, request.body?.contentLength()?.coerceAtLeast(0) ?: 0) }
        chain.proceed(request)
    }
}
