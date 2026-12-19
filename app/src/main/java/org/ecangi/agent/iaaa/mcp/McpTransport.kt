package org.ecangi.agent.iaaa.mcp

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

/** The failure kinds a caller can tell apart; the message never carries a secret. */
internal class McpFailure(val code: String, message: String = code) : Exception(message)

/**
 * Streamable-HTTP transport for one remote MCP server: https only, public addresses only (checked at connect time,
 * so DNS cannot change between check and use), redirects never followed (a credential never leaves its host),
 * bounded responses.
 */
internal class McpTransport(
    private val client: OkHttpClient = defaultClient(),
    private val maxBytes: Int = MAX_RESPONSE_BYTES
) {
    class Session(val url: String, var id: String? = null, var protocol: String? = null)

    /** POSTs [body]. Returns the response text, or null for an accepted notification (HTTP 202). */
    fun post(session: Session, body: String, token: String?): String? {
        val uri = checkedUri(session.url)
        val builder = Request.Builder().url(uri.toString())
            .header("Accept", "application/json, text/event-stream")
            .post(body.toRequestBody("application/json".toMediaType()))
        session.id?.let { builder.header("Mcp-Session-Id", it) }
        session.protocol?.let { builder.header("MCP-Protocol-Version", it) }
        if (!token.isNullOrBlank()) builder.header("Authorization", "Bearer $token")
        return try {
            client.newCall(builder.build()).execute().use { response ->
                response.header("Mcp-Session-Id")?.takeIf { it.length in 1..200 }?.let { session.id = it }
                when {
                    response.code == 202 -> null
                    response.isRedirect -> throw McpFailure("REDIRECT")
                    response.code == 401 || response.code == 403 -> throw McpFailure("AUTH")
                    response.code == 429 -> throw McpFailure("RATE_LIMITED")
                    !response.isSuccessful -> throw McpFailure("HTTP_${response.code}")
                    else -> {
                        val source = response.body?.source() ?: throw McpFailure("EMPTY")
                        val bytes = source.readByteArray(maxBytes.toLong() + 1)
                        if (bytes.size > maxBytes) throw McpFailure("TOO_LARGE")
                        bytes.toString(Charsets.UTF_8)
                    }
                }
            }
        } catch (e: McpFailure) {
            throw e
        } catch (_: IOException) {
            throw McpFailure("NETWORK")
        }
    }

    companion object {
        const val MAX_RESPONSE_BYTES = 2 * 1024 * 1024

        fun checkedUri(url: String): URI {
            val uri = runCatching { URI(url) }.getOrNull() ?: throw McpFailure("BAD_URL")
            if (uri.scheme != "https" || uri.userInfo != null || uri.host.isNullOrBlank() || uri.fragment != null)
                throw McpFailure("BAD_URL")
            return uri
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

        fun defaultClient(dns: Dns = publicOnly()): OkHttpClient = OkHttpClient.Builder()
            .dns(dns).followRedirects(false).followSslRedirects(false)
            .connectTimeout(8, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).build()
    }
}
