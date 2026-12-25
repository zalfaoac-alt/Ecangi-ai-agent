package org.ecangi.agent.iaaa.spend

import okhttp3.Interceptor
import okhttp3.Response
import org.ecangi.agent.iaaa.ProviderFailure
import org.ecangi.agent.iaaa.selfcheck.AuditPaidCalls
import org.ecangi.agent.iaaa.selfcheck.TraceRuntime
import org.json.JSONObject
import java.io.IOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.time.Instant
import javax.net.ssl.SSLHandshakeException

/**
 * Meters every DeepSeek reply (model, cache hit, cache miss, output) in dollars, and stops a paid call before it is
 * sent once the owner's own budget for DeepSeek is reached. With no budget it never blocks anything.
 * A reply that was lost may have been charged: it is recorded as unknown, with its [SpendBound] when there is one.
 */
class SpendInterceptor(
    private val status: () -> SpendMeter.Status,
    private val record: (Instant, Long?) -> Unit,
    private val reachedText: (SpendMeter.Status) -> String,
    private val clock: () -> Instant = Instant::now,
    private val unknown: (Instant, Long?) -> Unit = { at, _ -> record(at, null) }
) : Interceptor {
    private val inFlight = SpendInFlight()

    override fun intercept(chain: Interceptor.Chain): Response {
        val bound = chain.request().tag(SpendBound::class.java)
        val arrived = inFlight.enter(bound, ::requireBudget)
        var streaming = false
        try {
            val audit = chain.request().tag(AuditPaidCalls::class.java)
            val permit = audit?.beforeDispatch(SpendMeter.DEEPSEEK)
            var actual: Long? = null
            var wireError: String? = "NETWORK"
            val trace = chain.request().tag(TraceRuntime.TransportEvidence::class.java)
            try {
                val response = proceed(chain, bound)
                wireError = wireError(response.code)
                streaming = response.isSuccessful && isStream(response)
                if (streaming) return tapped(response, bound, arrived)
                if (response.isSuccessful) actual = settle(response, bound)
                else if (response.code >= SERVER_ERROR) unknown(clock(), bound?.micros)
                return response
            } finally {
                trace?.finish(actual, wireError)
                if (permit != null) audit.afterDispatch(permit, actual)
            }
        } finally {
            if (!streaming) arrived()
        }
    }

    /**
     * With a budget, a request leaves only when everything already counted, plus what is on its way, plus its OWN
     * upper bound, still fits. A request without a bound, an unbounded month, or a sum that overflows is refused
     * before it is sent. Without a budget nothing is checked.
     */
    private fun requireBudget(onTheWay: Long, own: Long?) {
        val now = status()
        val budget = now.budget ?: return
        val total = if (now.beyondCounting || own == null) null
        else try {
            Math.addExact(Math.addExact(now.month, now.atMost ?: 0L), Math.addExact(onTheWay, own))
        } catch (_: ArithmeticException) { null }
        if (total == null || total > budget) throw SpendMeter.BudgetReached(SpendMeter.DEEPSEEK, reachedText(now))
    }

    private fun proceed(chain: Interceptor.Chain, bound: SpendBound?): Response = try {
        chain.proceed(chain.request())
    } catch (e: IOException) {
        if (!neverLeft(e)) unknown(clock(), bound?.micros)
        throw e
    }

    /** Null when the reply does not say what it cost. */
    private fun settle(response: Response, bound: SpendBound?): Long? {
        val body = runCatching { response.peekBody(PEEK_BYTES).string() }.getOrNull()
        val micros = body?.let(::cost)?.micros
        if (micros == null) unknown(clock(), bound?.micros) else record(clock(), micros)
        return micros
    }

    private fun wireError(code: Int): String? = when (code) {
        in 200..299 -> null
        401, 403 -> "AUTH"
        429 -> "RATE_LIMIT"
        in 500..599 -> "HTTP_5XX"
        else -> "PROVIDER"
    }

    companion object {
        private const val SERVER_ERROR = 500
        private const val PEEK_BYTES = 8_000_000L

        /** Pure: failures of before the request was sent; everything else may have reached the service. */
        internal fun neverLeft(e: IOException): Boolean = when (e) {
            is ProviderFailure.Unavailable, is UnknownHostException, is ConnectException, is NoRouteToHostException,
            is SSLHandshakeException -> true
            is SocketTimeoutException -> e.message.orEmpty().startsWith("failed to connect")
            else -> false
        }
    }

    private fun isStream(response: Response) =
        response.header("Content-Type").orEmpty().contains("text/event-stream", ignoreCase = true) ||
            response.body?.contentType()?.subtype.equals("event-stream", ignoreCase = true)

    /** A streamed reply is metered when its stream ends (or is cut), never by buffering it first. */
    private fun tapped(response: Response, bound: SpendBound?, arrived: () -> Unit): Response {
        val body = response.body ?: return response.also { arrived() }
        val tap = StreamUsageTap(body) { line ->
            val micros = line?.let(::cost)?.micros
            if (micros == null) unknown(clock(), bound?.micros) else record(clock(), micros)
            arrived()
        }
        return response.newBuilder().body(tap).build()
    }

    data class Cost(val micros: Long?)

    /** Pure: the cost of one reply body; null when the body carries no usage and no answer. */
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
