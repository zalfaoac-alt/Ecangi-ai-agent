package org.ecangi.agent.iaaa.spend

import okhttp3.Interceptor
import okhttp3.Response
import org.json.JSONObject
import java.time.Instant
import org.ecangi.agent.iaaa.selfcheck.AuditPaidCalls

/**
 * Meters every DeepSeek reply (model, cache hit, cache miss, output) in dollars, and stops a paid call before it is
 * sent once the owner's own budget for DeepSeek is reached. With no budget it never blocks anything.
 */
class SpendInterceptor(
    private val status: () -> SpendMeter.Status,
    private val record: (Instant, Long?) -> Unit,
    private val reachedText: (SpendMeter.Status) -> String,
    private val clock: () -> Instant = Instant::now
) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val now = status()
        if (now.reached) throw SpendMeter.BudgetReached(SpendMeter.DEEPSEEK, reachedText(now))
        val audit = chain.request().tag(AuditPaidCalls::class.java)
        val permit = audit?.beforeDispatch(SpendMeter.DEEPSEEK)
        var actual: Long? = null
        var wireError: String? = "NETWORK"
        val trace = chain.request().tag(org.ecangi.agent.iaaa.selfcheck.TraceRuntime.TransportEvidence::class.java)
        try {
            val response = chain.proceed(chain.request())
            wireError = when (response.code) {
                in 200..299 -> null
                401, 403 -> "AUTH"
                429 -> "RATE_LIMIT"
                in 500..599 -> "HTTP_5XX"
                else -> "PROVIDER"
            }
            if (response.isSuccessful && isStream(response)) return tapped(response)
            if (response.isSuccessful) {
                val body = runCatching { response.peekBody(8_000_000).string() }.getOrNull()
                body?.let(::cost)?.let {
                    actual = it.micros
                    record(clock(), it.micros)
                }
            }
            return response
        } finally {
            trace?.finish(actual, wireError)
            if (permit != null) audit.afterDispatch(permit, actual)
        }
    }

    private fun isStream(response: Response) =
        response.header("Content-Type").orEmpty().contains("text/event-stream", ignoreCase = true) ||
            response.body?.contentType()?.subtype.equals("event-stream", ignoreCase = true)

    /** A streamed reply is metered when its stream ends (or is cut), never by buffering it first. */
    private fun tapped(response: Response): Response {
        val body = response.body ?: return response
        val tap = StreamUsageTap(body) { line ->
            record(clock(), line?.let(::cost)?.micros)
        }
        return response.newBuilder().body(tap).build()
    }

    data class Cost(val micros: Long?)

    /** Pure: the cost of one reply body; null when the body carries no usage (nothing is recorded then). */
    fun cost(body: String): Cost? = runCatching {
        val json = JSONObject(body)
        // A reply with no usage block still cost something: recorded as unavailable, never as zero.
        val usage = json.optJSONObject("usage") ?: return if (json.has("choices")) Cost(null) else null
        fun tokens(name: String): Long? = when (val raw = usage.opt(name)) {
            is Int -> raw.toLong().takeIf { it >= 0 }
            is Long -> raw.takeIf { it >= 0 }
            else -> null
        }
        val prompt = tokens("prompt_tokens") ?: return Cost(null)
        val output = tokens("completion_tokens") ?: return Cost(null)
        val cached = tokens("prompt_cache_hit_tokens") ?: return Cost(null)
        if (cached > prompt) return Cost(null)
        Cost(SpendMeter.costMicros(json.optString("model"), clock(), prompt, cached, output))
    }.getOrNull()
}
