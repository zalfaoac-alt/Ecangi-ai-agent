package org.ecangi.agent.iaaa.provider

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.ecangi.agent.iaaa.awaitCancellable
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

private const val CATALOG_CONNECT_SECONDS = 10L
private const val CATALOG_REQUEST_SECONDS = 30L
private const val MAX_MODEL_ID_LENGTH = 200
private const val MICRODOLLARS_PER_DOLLAR = 1_000_000

/** Optional metadata is a claim from the endpoint, never an entitlement, price guarantee or exam pass. */
data class DiscoveredModel(val id: String, val context: Int?, val tools: Boolean?,
                           val inputUsdPerMillion: Double?, val outputUsdPerMillion: Double?,
                           /** The service lists it among models that keep nothing of a request; null: not known. */
                           val keepsNothing: Boolean? = null) {
    val free: Boolean get() = inputUsdPerMillion == 0.0 && outputUsdPerMillion == 0.0
}

/** Presets only fill the address. No key, model selection, network call or permission is implied. */
enum class ProviderPreset(val label: String, val url: String) {
    OPEN_ROUTER("OpenRouter", "https://openrouter.ai/api/v1"),
    TOGETHER("Together AI", "https://api.together.ai/v1"),
    FIREWORKS("Fireworks AI", "https://api.fireworks.ai/inference/v1"),
    HUGGING_FACE("Hugging Face", "https://router.huggingface.co/v1"),
    RUNPOD("Runpod", ""), VAST("Vast.ai", ""), PRIVATE("Private / self-hosted", "")
}

/** A read-only, owner-requested catalog query. No history, tool, memory or inference is sent. */
class ProviderCatalog(client: OkHttpClient = ProviderWire.client {}) {
    private val http = client.newBuilder().followRedirects(false).followSslRedirects(false)
        .retryOnConnectionFailure(false).connectTimeout(CATALOG_CONNECT_SECONDS, TimeUnit.SECONDS)
        .readTimeout(CATALOG_REQUEST_SECONDS, TimeUnit.SECONDS).callTimeout(CATALOG_REQUEST_SECONDS, TimeUnit.SECONDS)
            .build()

    /**
     * OpenRouter only: its free models that can use tools, those that keep nothing of a request first. Eagle's free
     * route accepts no other kind, so a model outside this list would only fail its test.
     */
    suspend fun discoverFree(address: String, key: String): List<DiscoveredModel> {
        val free = discover(address, key).filter { it.id.endsWith(FREE) && it.free && it.tools != false }
        val private = runCatching { list(address, "endpoints/zdr", key) }.getOrElse {
            if (it is kotlinx.coroutines.CancellationException) throw it else null
        }?.filter { it.free }?.map { it.id.removeSuffix(FREE) }?.toSet() ?: return free
        return free.map { it.copy(keepsNothing = it.id.removeSuffix(FREE) in private) }
            .sortedByDescending { it.keepsNothing }
    }

    suspend fun discover(address: String, key: String): List<DiscoveredModel> = list(address, "models", key)

    private suspend fun list(address: String, path: String, key: String): List<DiscoveredModel> {
        val base = requireNotNull(BackupModel.address(address)) { "Invalid provider endpoint" }
        require(key.isNotBlank() && key.all { it in '!'..'~' }) { "Invalid provider credential" }
        val request = Request.Builder().url("$base/$path").header("Authorization", "Bearer $key").get().build()
        return http.awaitCancellable(request) { response ->
            if (!response.isSuccessful) throw compatibleHttpFailure(response.code, "")
            val source = catalogSource(response.body)
            try {
                parse(source.readUtf8(), base.toHttpUrlOrNull()?.host in setOf("openrouter.ai", "eu.openrouter.ai",
                    "us.openrouter.ai"))
            } catch (_: Exception) {
                throw IOException("Provider catalog was not readable")
            }
        }
    }

    private fun catalogSource(body: okhttp3.ResponseBody?): okio.BufferedSource {
        val source = body?.source() ?: throw IOException("Provider catalog is empty")
        if (source.request(MAX_BYTES + 1)) throw IOException("Provider catalog exceeds the size limit")
        return source
    }

    companion object {
        private const val MAX_BYTES = 4L * 1024 * 1024
        private const val MAX_MODELS = 5000
        private const val FREE = ":free"
        internal fun parse(raw: String, perTokenPricing: Boolean = false): List<DiscoveredModel> {
            val array = if (raw.trimStart().startsWith("[")) JSONArray(raw) else JSONObject(raw).getJSONArray("data")
            return (0 until minOf(array.length(), MAX_MODELS)).mapNotNull { i ->
                val entry = array.optJSONObject(i) ?: return@mapNotNull null
                val id = entry.optString("id").ifEmpty { entry.optString("model_id") }.takeIf {
                    it.length in 1..MAX_MODEL_ID_LENGTH && it.none(Char::isISOControl) && it.isNotBlank()
                } ?: return@mapNotNull null
                val context = listOf("context_length", "context_window").firstNotNullOfOrNull {
                    entry.optString(it).toBigDecimalOrNull()?.let { n -> runCatching { n.intValueExact() }.getOrNull() }?.takeIf { n -> n > 0 }
                }
                val parameters = entry.optJSONArray("supported_parameters")
                val tools = parameters?.let { a -> (0 until a.length()).any { a.optString(it) == "tools" } }
                val pricing = entry.optJSONObject("pricing").takeIf { perTokenPricing }
                fun price(field: String) = pricing?.optString(field)?.toBigDecimalOrNull()?.takeIf { it.signum() >= 0 }?.let { exact ->
                    // A price too small for a Double is not "free": only a written zero is zero.
                    (exact.toDouble() * MICRODOLLARS_PER_DOLLAR).takeIf { it.isFinite() && (it == 0.0) == (exact.signum() == 0) }
                }
                DiscoveredModel(id, context, tools, price("prompt"), price("completion"))
            }.distinctBy { it.id }
        }
    }
}
