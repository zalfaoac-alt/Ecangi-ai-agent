package org.ecangi.agent.iaaa.mcp

import org.ecangi.agent.iaaa.HttpStatus
import okhttp3.Dns
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.ecangi.agent.iaaa.SafePublicPageFetcher
import java.io.IOException
import java.net.InetAddress
import java.net.URI
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit
import org.ecangi.agent.iaaa.diag.Service
import org.ecangi.agent.iaaa.diag.ServiceWatch

/** The failure kinds a caller can tell apart; the message never carries a secret. */
internal class McpFailure(
    val code: String, message: String = code,
    /** The request may have crossed to the other side. False only when Eagle itself knows that it never left. */
    val sent: Boolean = false
) : Exception(message) {
    fun afterSending(): McpFailure = McpFailure(code, message ?: code, sent = true)
}

/**
 * Streamable-HTTP transport for one remote MCP server: https only, public addresses only (checked at connect time,
 * so DNS cannot change between check and use), redirects never followed (a credential never leaves its host),
 * bounded responses.
 */
internal class McpTransport(
    private val client: OkHttpClient = defaultClient().newBuilder()
        .eventListenerFactory(org.ecangi.agent.iaaa.diag.ServiceWatchDeadline.factory())
        .addInterceptor(ServiceWatch.on { Service(Service.Kind.MCP, it) }).build(),
    private val maxBytes: Int = MAX_RESPONSE_BYTES
) {
    class Session(val url: String, var id: String? = null, var protocol: String? = null)

    /** The authority generation this transport was made in; null when it was made while MCP was not allowed. */
    private val born: Long? = McpAuthority.current()

    private fun requireAllowed() {
        val now = McpAuthority.current()
        if (born == null || now == null || now != born) throw McpFailure("STOPPED")
    }

    /** POSTs [body]. Returns the response text, or null for an accepted notification (HTTP 202). */
    fun post(session: Session, body: String, token: String?, replyTo: Long? = null): String? {
        requireAllowed()
        val uri = checkedUri(session.url)
        val builder = Request.Builder().url(uri.toString())
            .header("Accept", "application/json, text/event-stream")
            .post(body.toRequestBody("application/json".toMediaType()))
        session.id?.let { builder.header("Mcp-Session-Id", it) }
        session.protocol?.let { builder.header("MCP-Protocol-Version", it) }
        if (!token.isNullOrBlank()) builder.header("Authorization", "Bearer $token")
        return try {
            val call = client.newCall(builder.build())
            active += call
            // Checked again after registration: a Stop between the first check and here cancels this call too.
            if (McpAuthority.current() != born) call.cancel()
            try { call.execute().use { response -> decodeResponse(response, session, replyTo) } } finally { active -= call }
        } catch (e: McpFailure) {
            throw e.afterSending()
        } catch (e: IOException) {
            throw McpFailure(if (e.message == "Canceled") "CANCELLED" else "NETWORK", sent = true)
        }
    }

    private fun decodeResponse(response: okhttp3.Response, session: Session, replyTo: Long?): String? {
        response.header("Mcp-Session-Id")?.takeIf { it.length in 1..200 }?.let { session.id = it }
        if (response.code == HttpStatus.ACCEPTED) return null
        val code = when {
            response.isRedirect -> "REDIRECT"
            response.code == HttpStatus.UNAUTHORIZED || response.code == HttpStatus.FORBIDDEN -> "AUTH"
            response.code == HttpStatus.TOO_MANY_REQUESTS -> "RATE_LIMITED"
            !response.isSuccessful -> "HTTP_${response.code}"
            else -> null
        }
        if (code != null) throw McpFailure(code)
        return readBody(response, replyTo)
    }

    private fun readBody(response: okhttp3.Response, replyTo: Long?): String {
        val source = response.body?.source() ?: throw McpFailure("EMPTY")
        val stream = response.header("Content-Type").orEmpty().startsWith("text/event-stream", ignoreCase = true)
        if (stream && replyTo != null) return readUntilReply(source, replyTo)
        if (source.request(maxBytes.toLong() + 1)) throw McpFailure("TOO_LARGE")
        return source.readByteArray().toString(Charsets.UTF_8)
    }

    /**
     * A server-sent stream may stay open after the answer: read event by event and stop at the first complete one that
     * answers [id], so a server that keeps the connection alive cannot hold the call until the deadline.
     */
    internal fun readUntilReply(source: okio.BufferedSource, id: Long): String {
        val text = StringBuilder()
        var bytes = 0L
        var eventStart = 0
        while (true) {
            val read = readBoundedLine(source, maxBytes - bytes) ?: return text.toString()   // the stream ended
            bytes += read.bytes
            val line = read.text.removeSuffix("\r")
            if (bytes > maxBytes) throw McpFailure("TOO_LARGE")
            text.append(line).append('\n')
            if (line.isEmpty()) {
                // Only the event that just ended is parsed, so a flood of empty lines or events stays linear.
                val event = text.substring(eventStart)
                eventStart = text.length
                if (event.isNotBlank() && McpJsonRpc.reply(event, id) != null) return text.toString()
            }
        }
    }

    /** [bytes] is what left the wire, the newline included only if there was one, whatever the text decodes to. */
    private class Line(val text: String, val bytes: Long)

    /** One line, never buffering more than [room] bytes of it; null at the end of the stream. */
    private fun readBoundedLine(source: okio.BufferedSource, room: Long): Line? {
        if (room < 0) throw McpFailure("TOO_LARGE")
        val end = source.indexOf('\n'.code.toByte(), 0, room + 1)
        if (end < 0 && source.request(room + 1)) throw McpFailure("TOO_LARGE")   // more than the room, no newline
        return when {
            end >= 0 -> Line(source.readUtf8(end), end + 1).also { source.skip(1) }
            source.exhausted() -> null
            else -> source.readByteString().let { Line(it.utf8(), it.size.toLong()) }   // no newline at the end
        }
    }

    companion object {
        const val MAX_RESPONSE_BYTES = 2 * 1024 * 1024
        /** One request, start to finish: a stream of slow chunks cannot outlast this. */
        const val CALL_DEADLINE_SECONDS = 60L
        private val active: MutableSet<okhttp3.Call> = java.util.concurrent.ConcurrentHashMap.newKeySet()

        /** Lets the registry lookup be cancelled by the same Stop as every other MCP request. */
        fun <T> tracked(call: okhttp3.Call, block: () -> T): T {
            active += call
            try { return block() } finally { active -= call }
        }

        /** Stops every request in flight now (the owner pressed Stop, or the run was cancelled). */
        fun cancelAll() { active.toList().forEach { it.cancel() } }

        fun checkedUri(url: String): URI {
            val uri = runCatching { URI(url) }.getOrNull()
            if (uri == null || !plainUri(uri) || !publicHost(uri)) throw McpFailure("BAD_URL")
            return uri
        }

        // Query strings may carry API keys, and literal/local addresses bypass the DNS gate.
        private fun plainUri(uri: URI): Boolean {
            val plain = uri.userInfo == null && uri.fragment == null && uri.rawQuery == null
            return uri.scheme == "https" && plain && !uri.host.isNullOrBlank()
        }

        private fun publicHost(uri: URI): Boolean {
            val host = uri.host.lowercase().trimEnd('.')
            val literal = host.startsWith("[") || host.all { it.isDigit() || it == '.' } || host.contains(':')
            val local = !host.contains('.') || host == "localhost" || host.endsWith(".local") || host.endsWith(".internal")
            return !literal && !local && (uri.port == -1 || uri.port == 443)
        }

        /** Resolves only to public unicast addresses; anything else is refused when the connection is made. */
        fun publicOnly(resolver: (String) -> List<InetAddress> = { InetAddress.getAllByName(it).toList() }): Dns =
            object : Dns {
                override fun lookup(hostname: String): List<InetAddress> {
                    val addresses = resolver(hostname)
                    if (addresses.isEmpty() || addresses.any(SafePublicPageFetcher::isForbiddenAddress))
                        throw UnknownHostException("not a public address")
                    return addresses
                }
            }

        /** One spelling per address, so the same server cannot be added twice under a different case or dot. */
        fun canonicalUrl(url: String): String = checkedUri(url).let {
            "https://" + it.host.lowercase().trimEnd('.') + (it.rawPath.takeIf { p -> p.isNotEmpty() } ?: "/")
        }

        fun defaultClient(dns: Dns = publicOnly()): OkHttpClient = OkHttpClient.Builder()
            .dns(dns).proxy(java.net.Proxy.NO_PROXY).followRedirects(false).followSslRedirects(false)
            .retryOnConnectionFailure(false)
            .connectTimeout(8, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS)
            .callTimeout(CALL_DEADLINE_SECONDS, TimeUnit.SECONDS).build()
    }
}
