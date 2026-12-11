package org.ecangi.agent.iaaa.spend

import okhttp3.Interceptor
import okhttp3.Response
import org.json.JSONObject
import java.time.Instant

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
        val response = chain.proceed(chain.request())
        if (response.isSuccessful) {
            val body = runCatching { response.peekBody(8_000_000).string() }.getOrNull()
            body?.let(::cost)?.let { record(clock(), it.micros) }
        }
        return response
    }

    data class Cost(val micros: Long?)

    /** Pure: the cost of one reply body; null when the body carries no usage (nothing is recorded then). */
    fun cost(body: String): Cost? = runCatching {
        val json = JSONObject(body)
        // A reply with no usage block still cost something: recorded as unavailable, never as zero.
        val usage = json.optJSONObject("usage") ?: return if (json.has("choices")) Cost(null) else null
        Cost(SpendMeter.costMicros(json.optString("model"), clock(), usage.optLong("prompt_tokens"),
            usage.optLong("prompt_cache_hit_tokens"), usage.optLong("completion_tokens")))
    }.getOrNull()
}
