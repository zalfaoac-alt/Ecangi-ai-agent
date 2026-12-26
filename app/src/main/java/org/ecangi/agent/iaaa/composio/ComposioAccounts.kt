package org.ecangi.agent.iaaa.composio

import java.io.IOException
import java.util.concurrent.TimeUnit
import okhttp3.Authenticator
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.ecangi.agent.iaaa.diag.ServiceWatch
import org.json.JSONException
import org.json.JSONObject

/**
 * The owner's linked accounts as the provider has them now, and ending one of them. Only the accounts screen uses
 * this, after his own press and confirmation; no tool of the model leads here.
 */
internal class ComposioAccounts(private val credential: () -> String, client: OkHttpClient = OkHttpClient()) {
    data class Row(val id: String, val toolkit: String, val label: String, val state: String)

    /** Only what was seen: an account counts as gone when the provider's own list no longer offers it. */
    enum class End {
        /** Gone from the provider, and the app itself withdrew the access. */
        GONE,
        /** Gone from the provider; the app gave no sign that it withdrew the access on its side. */
        GONE_APP_NOT_CONFIRMED,
        /** The request went out and what happened to it is not known. */
        UNKNOWN,
        /** The account is still linked. */
        STILL_LINKED
    }

    private val http = client.newBuilder().followRedirects(false).followSslRedirects(false)
        .retryOnConnectionFailure(false).authenticator(Authenticator.NONE).proxyAuthenticator(Authenticator.NONE)
        .cache(null).addInterceptor(ServiceWatch.composio)
        .connectTimeout(CONNECT_SECONDS, TimeUnit.SECONDS).callTimeout(CALL_SECONDS, TimeUnit.SECONDS).build()
    private val accounts = "https://backend.composio.dev/api/v3.1/connected_accounts".toHttpUrl()

    fun list(): List<Row> {
        val url = accounts.newBuilder().addQueryParameter("user_ids", "owner")
            .addQueryParameter("limit", "$MOST").build()
        val (code, body) = send(Request.Builder().url(url))
        if (code !in OK) throw refused(code)
        val listing = parsed(body)
        // A list cut short would make a linked account look gone.
        if (!listing.isNull("next_cursor") && listing.optString("next_cursor").isNotEmpty())
            throw ComposioFailure(ComposioError.PROVIDER)
        val items = listing.optJSONArray("items") ?: throw ComposioFailure(ComposioError.PROVIDER)
        return (0 until items.length()).mapNotNull { items.optJSONObject(it) }.mapNotNull { row ->
            val id = row.optString("id").takeIf(::owned)
            val toolkit = row.optJSONObject("toolkit")?.optString("slug")?.takeIf(ComposioClient::id)
            if (id == null || toolkit == null || row.opt("user_id") != "owner") null
            else Row(id, toolkit, row.optString("alias").filterNot(::hidden).take(MOST_LABEL).ifBlank { id },
                ComposioLinkState.ofAccount(row))
        }
    }

    /**
     * Ends one link: first the app is asked to withdraw the access (not every app can), then the account is removed,
     * then the list is read again. Throws only when nothing was sent.
     */
    fun disconnect(id: String): End {
        if (!owned(id)) throw ComposioFailure(ComposioError.NOT_FOUND)
        val one = accounts.newBuilder().addPathSegment(id).build()
        val withdrawn = try {
            val (code, body) = send(Request.Builder().url(one.newBuilder().addPathSegment("revoke").build())
                .post(ByteArray(0).toRequestBody()))
            if (code == UNAUTHORIZED) throw refused(code)
            code in OK && parsed(body).optJSONObject("connected_account")?.opt("status") == "REVOKED"
        } catch (e: ComposioFailure) {
            if (e.code == ComposioError.AUTH) throw e
            false
        }
        val answered = runCatching { send(Request.Builder().url(one).delete()).first }.getOrNull()
        val left = try { list().filter { it.id == id } } catch (_: ComposioFailure) { return End.UNKNOWN }
        return when {
            left.none { it.state in LIVE } && withdrawn -> End.GONE
            left.isEmpty() -> End.GONE_APP_NOT_CONFIRMED
            answered == null -> End.UNKNOWN
            else -> End.STILL_LINKED
        }
    }

    private fun refused(code: Int) = ComposioFailure(when (code) {
        UNAUTHORIZED -> ComposioError.AUTH
        TOO_MANY -> ComposioError.RATE_LIMIT
        else -> ComposioError.PROVIDER
    }, httpStatus = code)

    private fun parsed(body: String) = try { JSONObject(body) } catch (_: JSONException) {
        throw ComposioFailure(ComposioError.PROVIDER)
    }

    private fun send(request: Request.Builder): Pair<Int, String> {
        val key = credential()
        if (key.isBlank() || key.length > MOST_KEY || key.any { it.code !in PRINTABLE })
            throw ComposioFailure(ComposioError.AUTH)
        return try {
            ComposioCalls.exchange(http.newCall(request.header("x-api-key", key).build())) { response ->
                val raw = response.peekBody(MOST_BYTES + 1).bytes()
                if (raw.size > MOST_BYTES) throw ComposioFailure(ComposioError.PROVIDER)
                response.code to raw.toString(Charsets.UTF_8)
            }
        } catch (e: ComposioFailure) {
            throw e
        } catch (_: IOException) {
            throw ComposioFailure.network(timedOut = false)
        }
    }

    companion object {
        private const val CONNECT_SECONDS = 10L
        private const val CALL_SECONDS = 25L
        private const val MOST = 100
        private const val MOST_LABEL = 80
        private const val MOST_KEY = 512
        private const val MOST_BYTES = 1_048_576L
        private const val UNAUTHORIZED = 401
        private const val TOO_MANY = 429
        private val OK = 200..299
        private val PRINTABLE = 33..126
        private val LIVE = setOf("connected", "pending", "unknown")

        private fun hidden(c: Char) = c.isISOControl() || Character.getType(c) == Character.FORMAT.toInt()

        /** An account of the provider; his direct mailbox is kept on the phone and is no such account. */
        fun owned(id: String) = ComposioClient.id(id) && !id.startsWith(DirectGmailAccount.PREFIX) &&
            (id.startsWith("ca_") && id.length > "ca_".length || id.startsWith("coup_") && id.length > "coup_".length)
    }
}
