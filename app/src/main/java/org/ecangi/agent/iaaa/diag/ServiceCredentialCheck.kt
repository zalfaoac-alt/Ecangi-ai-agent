package org.ecangi.agent.iaaa.diag

import kotlinx.coroutines.CancellationException
import okhttp3.OkHttpClient
import okhttp3.Request
import org.ecangi.agent.iaaa.awaitCancellable
import org.json.JSONObject
import org.json.JSONTokener
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Credential response evidence only: never a claim that generation, search, a linked account or free quota works. */
internal object ServiceCredentialCheck {
    const val MAX_AGE = 24 * 3_600_000L
    private const val MAX_BODY = 64 * 1024L
    enum class Status { AUTHORIZED, RESPONDED, NO_BALANCE, REFUSED, LIMITED, NETWORK, SERVICE_ERROR, UNVERIFIED }
    enum class Basis { METADATA, REQUEST_HTTP, STRUCTURED_RESPONSE }
    data class Evidence(val status: Status, val at: Long, val basis: Basis) {
        fun atTime(now: Long): Status = when {
            at <= 0 || now < at || now - at >= MAX_AGE -> Status.UNVERIFIED
            basis == Basis.REQUEST_HTTP && status == Status.AUTHORIZED -> Status.RESPONDED // legacy receipt
            else -> status
        }
        fun encode(): String = JSONObject().put("status", status.name).put("at", at).put("basis", basis.name).toString()
        companion object {
            fun decode(raw: String): Evidence? = runCatching {
                val reader = JSONTokener(raw)
                val o = reader.nextValue() as? JSONObject ?: return@runCatching null
                if (reader.nextClean() != '\u0000') return@runCatching null
                val at = when (val value = o.opt("at")) { is Int -> value.toLong(); is Long -> value; else -> return@runCatching null }
                val status = o.opt("status") as? String ?: return@runCatching null
                val basis = o.opt("basis") as? String ?: return@runCatching null
                Evidence(Status.valueOf(status), at, Basis.valueOf(basis)).takeIf { it.at > 0 }
            }.getOrNull()
        }
    }

    /** Match only the first-party host corresponding to the saved key. */
    fun providerFor(host: String): String? = when (host) {
        "api.deepseek.com" -> "deepseek"
        "generativelanguage.googleapis.com" -> "gemini"
        "api.tavily.com" -> "tavily"
        "api.exa.ai" -> "exa"
        "backend.composio.dev" -> "composio"
        else -> null
    }

    fun supported(provider: String): Boolean = provider in setOf("deepseek", "gemini", "tavily", "composio")

    /** Only fixed first-party metadata endpoints, authenticated in headers. No model/tool execution or prompt. */
    fun request(provider: String, key: String): Request? {
        if (key.isBlank() || key.any { it !in '!'..'~' }) return null
        val (url, header, value) = when (provider) {
            "deepseek" -> Triple("https://api.deepseek.com/user/balance", "Authorization", "Bearer $key")
            "gemini" -> Triple("https://generativelanguage.googleapis.com/v1beta/models?pageSize=1", "x-goog-api-key", key)
            "tavily" -> Triple("https://api.tavily.com/usage", "Authorization", "Bearer $key")
            "composio" -> Triple("https://backend.composio.dev/api/v3.1/toolkits?limit=1", "x-api-key", key)
            else -> return null // No general, non-inference Exa key endpoint verified.
        }
        return Request.Builder().url(url).header(header, value).get().build()
    }

    private fun objectOf(body: String): JSONObject? = runCatching {
        val reader = JSONTokener(body)
        (reader.nextValue() as? JSONObject)?.takeIf { reader.nextClean() == '\u0000' }
    }.getOrNull()

    fun fromHttp(code: Int): Status = when (code) {
        401, 403 -> Status.REFUSED
        402 -> Status.NO_BALANCE
        429 -> Status.LIMITED
        in 500..599 -> Status.SERVICE_ERROR
        in 200..299 -> Status.RESPONDED
        else -> Status.UNVERIFIED
    }

    fun classify(provider: String, code: Int, body: String): Status {
        if (code == 400 && provider == "gemini") {
            val details = objectOf(body)?.optJSONObject("error")?.optJSONArray("details")
            if (details != null && (0 until details.length()).any {
                    details.optJSONObject(it)?.opt("reason") == "API_KEY_INVALID"
                }) return Status.REFUSED
        }
        if (code != 200) return fromHttp(code).takeUnless { it == Status.RESPONDED } ?: Status.UNVERIFIED
        val o = objectOf(body) ?: return Status.UNVERIFIED
        if (!o.isNull("error")) return Status.UNVERIFIED
        return when (provider) {
            "deepseek" -> if (o.optJSONArray("balance_infos") == null) Status.UNVERIFIED
                else when (o.opt("is_available")) { true -> Status.AUTHORIZED; false -> Status.NO_BALANCE; else -> Status.UNVERIFIED }
            "gemini" -> if (o.optJSONArray("models") != null) Status.AUTHORIZED else Status.UNVERIFIED
            "tavily" -> if (o.optJSONObject("key") != null && o.optJSONObject("account") != null) Status.AUTHORIZED else Status.UNVERIFIED
            "composio" -> if (o.optJSONArray("items") != null) Status.AUTHORIZED else Status.UNVERIFIED
            else -> Status.UNVERIFIED
        }
    }

    /** Only the known search response schema can turn an ordinary HTTP success into operation evidence. */
    fun verifiedSearch(provider: String?, path: String, code: Int, body: String): Boolean {
        if (provider !in setOf("exa", "tavily") || path != "/search" || code != 200) return false
        val o = objectOf(body) ?: return false
        return o.isNull("error") && o.opt("success") != false && o.optJSONArray("results") != null
    }

    /** No redirect/retry or external call without an explicit settings action. */
    suspend fun check(provider: String, key: String, client: OkHttpClient = OkHttpClient()): Evidence {
        val request = request(provider, key)
        val status = if (request == null) Status.UNVERIFIED else try {
            client.newBuilder().followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false)
                .cache(null).authenticator(okhttp3.Authenticator.NONE).proxyAuthenticator(okhttp3.Authenticator.NONE)
                .callTimeout(15, TimeUnit.SECONDS).build().awaitCancellable(request) { response ->
                    classify(provider, response.code, response.peekBody(MAX_BODY + 1).string().takeIf {
                        it.toByteArray().size <= MAX_BODY
                    }.orEmpty())
                }
        } catch (e: CancellationException) { throw e }
          catch (_: IOException) { Status.NETWORK }
          catch (_: Exception) { Status.UNVERIFIED }
        return Evidence(status, System.currentTimeMillis(), Basis.METADATA)
    }
}
