package org.ecangi.agent.iaaa.provider

import okhttp3.OkHttpClient
import okhttp3.Request
import org.ecangi.agent.iaaa.awaitCancellable
import org.ecangi.agent.iaaa.ProviderFailure
import org.ecangi.agent.iaaa.StrictJson
import org.json.JSONObject

private const val BILLING_TIMEOUT_SECONDS = 10L

/**
 * The OpenAI-compatible chat shape by itself says nothing about billing. The documented
 * OpenRouter price filter and key spend ceiling are one supported billing protocol.
 * No arbitrary endpoint's self-reported price can activate this protocol.
 */
internal object TrustedFreeContract {
    private const val ORIGIN = "https://openrouter.ai/api/v1"
    private const val MAX_CATALOG_BYTES = 4L * 1024 * 1024
    private const val MAX_KEY_BYTES = 65_536L

    fun supports(model: BackupModel): Boolean = model.baseUrl == ORIGIN &&
        model.model.matches(Regex("[a-zA-Z0-9_.-]+/[a-zA-Z0-9_.-]+")) &&
        !model.model.startsWith("openrouter/") && !model.first &&
        model.prices == BackupModel.Prices(0.0, 0.0)

    private fun zero(value: Any?) = (value as? Number ?: value as? String)
        ?.toString()?.toBigDecimalOrNull()?.signum() == 0

    private fun proofObject(raw: String): JSONObject? = StrictJson.objectOrNull(raw)?.takeIf {
        it.isNull("error") && (!it.has("success") || it.opt("success") == true)
    }

    fun catalogZero(model: BackupModel, raw: String): Boolean = supports(model) && runCatching {
        val rows = proofObject(raw)?.getJSONArray("data") ?: return@runCatching false
        val exact = (0 until rows.length()).map { rows.getJSONObject(it) }
            .filter { it.opt("id") == model.model }.single()
        val price = exact.getJSONObject("pricing")
        listOf("prompt", "completion", "request", "image").all { zero(price.opt(it)) } &&
            price.keys().asSequence().all { zero(price.opt(it)) }
    }.getOrDefault(false)

    fun zeroKeyLimit(raw: String): Boolean = runCatching {
        val key = proofObject(raw)?.getJSONObject("data") ?: return@runCatching false
        key.opt("is_management_key") == false && key.opt("include_byok_in_limit") == true &&
            key.opt("limit") is Number && key.opt("limit_remaining") is Number &&
            zero(key.opt("limit")) && zero(key.opt("limit_remaining"))
    }.getOrDefault(false)

    /**
     * Proof is created only by an authenticated exact-origin read,
     * never by a UI checkbox or catalog from another host.
     */
    class Evidence private constructor(internal val fingerprint: String) {
        companion object {
            internal suspend fun verify(model: BackupModel, credential: String, client: OkHttpClient,
                                        current: () -> Unit): Evidence? {
                if (!supports(model)) return null
                val catalog = read("models", credential, client, current, MAX_CATALOG_BYTES)
                return if (catalogZero(model, catalog) && accountSafe(credential, client, current))
                    Evidence(model.fingerprint(credential)) else null
            }
        }
    }

    internal suspend fun accountSafe(credential: String, client: OkHttpClient, current: () -> Unit): Boolean =
        zeroKeyLimit(read("key", credential, client, current, MAX_KEY_BYTES))

    private suspend fun read(path: String, credential: String, client: OkHttpClient,
                             current: () -> Unit, maximum: Long): String {
        current()
        val request = Request.Builder().url("$ORIGIN/$path").header("Authorization", "Bearer $credential").get().build()
        val result = client.newBuilder().followRedirects(false).followSslRedirects(false)
            .retryOnConnectionFailure(false).callTimeout(BILLING_TIMEOUT_SECONDS, java.util.concurrent.TimeUnit.SECONDS)
            .build().awaitCancellable(request) { response ->
                val source = response.body?.source()
                if (!response.isSuccessful || source == null || source.request(maximum + 1))
                    throw ProviderNotDispatched("Free contract metadata is unavailable.")
                source.readUtf8()
            }
        current()
        return result
    }
}
