package org.ecangi.agent.iaaa.composio

import java.io.IOException
import java.util.concurrent.TimeUnit
import okhttp3.Authenticator
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.ecangi.agent.iaaa.diag.ServiceWatch
import org.json.JSONObject
import org.ecangi.agent.iaaa.StrictJson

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
        .cache(null).eventListenerFactory(org.ecangi.agent.iaaa.diag.ServiceWatchDeadline.factory(
            client.eventListenerFactory))
        .addInterceptor(ServiceWatch.composio)
        .connectTimeout(CONNECT_SECONDS, TimeUnit.SECONDS).callTimeout(CALL_SECONDS, TimeUnit.SECONDS).build()
    private val accounts = "https://backend.composio.dev/api/v3.1/connected_accounts".toHttpUrl()

    /** The apps he can connect; only his search words are sent. */
    fun directory(search: String, from: String? = null): AppDirectory.Found {
        val (code, body) = send(Request.Builder().url(AppDirectory.address(search, from)))
        if (code !in OK) throw refused(code)
        return AppDirectory.read(parsed(body)) ?: stop()
    }

    fun list(): List<Row> {
        val url = accounts.newBuilder().addQueryParameter("user_ids", "owner")
            .addQueryParameter("limit", "$MOST").build()
        val (code, body) = send(Request.Builder().url(url))
        if (code !in OK) throw refused(code)
        val listing = parsed(body)
        // A list cut short would make a linked account look gone.
        if (!listing.isNull("next_cursor") && listing.optString("next_cursor").isNotEmpty())
            stop()
        val items = listing.optJSONArray("items") ?: stop()
        val rows = (0 until items.length()).mapNotNull { at ->
            val row = items.optJSONObject(at) ?: stop()
            val user = row.opt("user_id") as? String ?: stop()
            if (user != "owner") null else {
                val id = (row.opt("id") as? String)?.takeIf(::owned) ?: stop()
                val toolkit = (row.optJSONObject("toolkit")?.opt("slug") as? String)?.takeIf(ComposioClient::id) ?:
                    stop()
                Row(id, toolkit, ComposioOffers.accountLabel(row.opt("alias"), id), ComposioLinkState.ofAccount(row))
            }
        }
        if (rows.map { it.id }.distinct().size != rows.size) stop()
        return rows
    }

    /**
     * Ends one link: first the app is asked to withdraw the access (not every app can), then the account is removed,
     * then the list is read again. Throws only when nothing was sent.
     */
    fun disconnect(id: String): End {
        if (!owned(id)) stop(ComposioError.NOT_FOUND)
        val one = accounts.newBuilder().addPathSegment(id).build()
        val withdrawn = try {
            val (code, body) = send(Request.Builder().url(one.newBuilder().addPathSegment("revoke").build())
                .post(ByteArray(0).toRequestBody()))
            if (code == UNAUTHORIZED) throw refused(code)
            val receipt = if (code in OK) parsed(body).optJSONObject("connected_account") else null
            receipt != null && receipt.opt("id") == id && receipt.opt("status") == "REVOKED"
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

    private fun stop(why: ComposioError = ComposioError.PROVIDER): Nothing = throw ComposioFailure(why)

    private fun refused(code: Int) = ComposioFailure(when (code) {
        UNAUTHORIZED -> ComposioError.AUTH
        TOO_MANY -> ComposioError.RATE_LIMIT
        else -> ComposioError.PROVIDER
    }, httpStatus = code)

    private fun parsed(body: String): JSONObject = StrictJson.objectOrNull(body) ?: stop()

    private fun send(request: Request.Builder): Pair<Int, String> {
        val key = credential()
        if (key.isBlank() || key.length > MOST_KEY || key.any { it.code !in PRINTABLE })
            stop(ComposioError.AUTH)
        return try {
            ComposioCalls.exchange(http.newCall(request.header("x-api-key", key).build())) { response ->
                val raw = response.peekBody(MOST_BYTES + 1).bytes()
                if (raw.size > MOST_BYTES) stop()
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
        private const val MOST_KEY = 512
        private const val MOST_BYTES = 1_048_576L
        private const val UNAUTHORIZED = 401
        private const val TOO_MANY = 429
        private val OK = 200..299
        private val PRINTABLE = 33..126
        private val LIVE = setOf("connected", "pending", "unknown")

        /** An account of the provider; his direct mailbox is kept on the phone and is no such account. */
        fun owned(id: String) = ComposioClient.id(id) && !id.startsWith(DirectGmailAccount.PREFIX) &&
            (id.startsWith("ca_") && id.length > "ca_".length || id.startsWith("coup_") && id.length > "coup_".length)
    }
}
