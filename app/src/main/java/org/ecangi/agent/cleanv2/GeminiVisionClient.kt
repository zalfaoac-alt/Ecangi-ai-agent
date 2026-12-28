package org.ecangi.agent.cleanv2

import org.ecangi.agent.iaaa.HttpStatus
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
import org.ecangi.agent.iaaa.awaitCancellable
import org.ecangi.agent.iaaa.governance.OutboundGuard
import java.io.IOException
import java.util.concurrent.TimeUnit
import org.ecangi.agent.iaaa.diag.Service
import org.ecangi.agent.iaaa.diag.ServiceWatch

/**
 * Gemini image analysis with the same resilience as the DeepSeek path:
 * network failures wait 1 s, 3 s, 6 s; HTTP 500/503/429 wait 2 s, 5 s, 10 s; HTTP 404 (model not found)
 * or a still-busy model moves to the fallback model, which is remembered. Waits are cancellable (Stop).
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
            OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
                .connectTimeout(10, TimeUnit.SECONDS)
                // 1600 px images (and up to 5 scanned pages) need more than 60 s on mobile networks.
                .readTimeout(120, TimeUnit.SECONDS).callTimeout(150, TimeUnit.SECONDS)
                .eventListenerFactory(org.ecangi.agent.iaaa.diag.ServiceWatchDeadline.factory())
                .addInterceptor(ServiceWatch.on(Service.Kind.GEMINI)).build()
        }

        private suspend fun http(model: String, key: String, body: String): Pair<Int, String> {
            val request = Request.Builder()
                .url("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent")
                .header("x-goog-api-key", key)
                .post(body.toRequestBody("application/json".toMediaType()))
                .build()
            val trace = kotlin.coroutines.coroutineContext[org.ecangi.agent.iaaa.selfcheck.TraceRuntime]?.transport("gemini", model)
            var code: String? = "NETWORK"
            try {
                return client.awaitCancellable(request) {
                    code = when (it.code) {
                        in HttpStatus.success -> null
                        HttpStatus.UNAUTHORIZED, HttpStatus.FORBIDDEN -> "AUTH"
                        HttpStatus.TOO_MANY_REQUESTS -> "RATE_LIMIT"
                        in HttpStatus.serverErrors -> "HTTP_5XX"
                        else -> "PROVIDER"
                    }
                    it.code to it.body?.string().orEmpty()
                }
            } finally { trace?.finish(null, code) }
        }
    }

    /** Returns the raw successful response body. */
    suspend fun generate(body: String): String = OutboundGuard.throughGemini(body, ::answer)

    private suspend fun answer(body: String): String {
        if (kotlin.coroutines.coroutineContext[org.ecangi.agent.iaaa.selfcheck.SelfCheckBoundary.Key] != null)
            throw org.ecangi.agent.iaaa.spend.SpendMeter.BudgetReached("gemini", "Gemini is not metered for Self-Audit.")
        val secret = key().trim()
        if (secret.isBlank()) throw GeminiKeyMissing()
        val meter = org.ecangi.agent.iaaa.spend.GeminiMeter.active
        meter?.before()
        val start = preferred.coerceIn(0, models.lastIndex)
        var last: IOException = GeminiModelUnavailable("no model tried")
        for (index in start..models.lastIndex) {
            val model = models[index]
            try {
                val raw = withRetry(model, secret, body)
                preferred = index
                meter?.after(model, raw)
                return raw
            } catch (e: GeminiModelUnavailable) {
                last = e
            } catch (e: GeminiBusy) {
                last = e
            }
        }
        throw last
    }

    private suspend fun withRetry(model: String, secret: String, body: String): String {
        var network = 0
        var busy = 0
        while (true) {
            val (code, raw) = try {
                org.ecangi.agent.iaaa.modules.WorkLease.require()   // work he switched off sends nothing, repeats included
                send(model, secret, body)
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                if (!ModelTransportRetry.isNetwork(e) || network >= networkDelays.size) throw e
                delay(networkDelays[network++])
                continue
            }
            when {
                code in HttpStatus.success -> return raw
                code == HttpStatus.NOT_FOUND -> throw GeminiModelUnavailable("$model HTTP 404")
                code == HttpStatus.TOO_MANY_REQUESTS || code == HttpStatus.INTERNAL_ERROR || code == HttpStatus.UNAVAILABLE -> {
                    if (busy >= busyDelays.size) throw GeminiBusy(code)
                    delay(busyDelays[busy++])
                }
                else -> throw IOException("Gemini Vision HTTP $code")
            }
        }
    }
}
