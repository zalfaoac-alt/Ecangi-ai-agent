package org.ecangi.agent.cleanv2

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.ecangi.agent.iaaa.GeminiBusy
import org.ecangi.agent.iaaa.GeminiKeyMissing
import org.ecangi.agent.iaaa.GeminiModelUnavailable
import org.ecangi.agent.iaaa.ModelTransportRetry
import org.ecangi.agent.iaaa.ProviderErrors
import org.ecangi.agent.iaaa.ProviderErrors.Kind
import org.ecangi.agent.iaaa.ProviderErrors.Vendor
import org.ecangi.agent.iaaa.awaitCancellable
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Gemini image analysis with the same resilience as the DeepSeek path:
 * A single budget of three retries across failures/model changes. Only a missing model
 * selects another configured model. Waits are cancellable (Stop).
 */
class GeminiVisionClient(
    private val key: () -> String,
    private val models: List<String> = MODELS,
    private val networkDelays: List<Long> = ModelTransportRetry.NETWORK_DELAYS,
    private val busyDelays: List<Long> = BUSY_DELAYS,
    private val send: suspend (model: String, key: String, body: String) -> Pair<Int, String> = { m, k, b -> http(m, k, b) }
) {
    companion object {
        /** A lighter model last: it usually has the largest free quota when the others are busy or limited. */
        val MODELS = listOf("gemini-3.6-flash", "gemini-flash-latest", "gemini-flash-lite-latest")
        val BUSY_DELAYS = listOf(2_000L, 5_000L, 10_000L)
        @Volatile internal var preferred = 0

        private val client: OkHttpClient by lazy {
            OkHttpClient.Builder().retryOnConnectionFailure(false).followRedirects(false).followSslRedirects(false)
                .connectTimeout(10, TimeUnit.SECONDS)
                // 1600 px images (and up to 5 scanned pages) need more than 60 s on mobile networks.
                .readTimeout(120, TimeUnit.SECONDS).callTimeout(150, TimeUnit.SECONDS).build()
        }

        private suspend fun http(model: String, key: String, body: String): Pair<Int, String> {
            val request = Request.Builder()
                .url("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent")
                .header("x-goog-api-key", key)
                .post(body.toRequestBody("application/json".toMediaType()))
                .build()
            return client.awaitCancellable(request) { it.code to it.body?.string().orEmpty() }
        }
    }

    /** Returns the raw successful response body. */
    suspend fun generate(body: String): String {
        val secret = key().trim()
        if (secret.isBlank()) throw GeminiKeyMissing()
        val start = preferred.coerceIn(0, models.lastIndex)
        var last: IOException = GeminiModelUnavailable("no model tried")
        val budget = RetryBudget()
        for (index in start..models.lastIndex) {
            val model = models[index]
            try {
                val raw = withRetry(model, secret, body, budget)
                preferred = index
                return raw
            } catch (e: GeminiModelUnavailable) {
                last = e
            }
        }
        throw last
    }

    private class RetryBudget(var used: Int = 0) {
        suspend fun waitFor(delays: List<Long>, error: IOException) {
            if (used >= ModelTransportRetry.MAX_RETRIES || used >= delays.size) throw error
            delay(delays[used++])
        }
    }

    private suspend fun withRetry(model: String, secret: String, body: String, budget: RetryBudget): String {
        while (true) {
            val (code, raw) = try {
                send(model, secret, body)
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                if (!ModelTransportRetry.isNetwork(e) && ProviderErrors.classify(e).kind != Kind.TRANSPORT) throw e
                budget.waitFor(networkDelays, e)
                continue
            }
            if (code in 200..299) return raw.takeIf { it.isNotBlank() }
                ?: throw ProviderErrors.InvalidResponse(Vendor.GEMINI, Kind.EMPTY_RESPONSE)
            when (ProviderErrors.httpKind(code)) {
                Kind.MODEL_UNAVAILABLE -> throw GeminiModelUnavailable("HTTP 404")
                Kind.RATE_LIMIT, Kind.SERVER, Kind.TIMEOUT -> budget.waitFor(busyDelays, GeminiBusy(code))
                else -> throw ProviderErrors.Http(Vendor.GEMINI, code)
            }
        }
    }
}
