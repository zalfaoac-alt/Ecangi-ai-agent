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
 * sent once the owner's own budget for DeepSeek is reached, or while he has set none.
 * A reply that was lost may have been charged: it is recorded as unknown, with its [SpendBound] when there is one.
 */
class SpendInterceptor(
    private val status: () -> SpendMeter.Status,
    private val record: (Instant, Long?) -> Unit,
    private val reachedText: (SpendMeter.Status) -> String,
    private val clock: () -> Instant = Instant::now,
    private val unknown: (Instant, Long?) -> Unit = { at, _ -> record(at, null) },
    private val admission: Admission = Admission({ status() })
) : Interceptor {
    data class Admission(val statusAt: (Instant) -> SpendMeter.Status, val durableStore: SpendMeter.Store? = null)
    private val durableStore = admission.durableStore
    private val inFlight = SpendInFlight()

    override fun intercept(chain: Interceptor.Chain): Response {
        val bound = chain.request().tag(SpendBound::class.java)
        val admittedAt = clock()
        val ticket = durableStore?.reserve(SpendMeter.DEEPSEEK, admittedAt, bound?.micros) {
            requireBudget(it, 0, false, bound)
        }
        val arrived = if (ticket != null) ({}) else inFlight.enterChecked(bound) { known, unknown ->
            requireBudget(admission.statusAt(admittedAt), known, unknown, bound)
        }
        val charge = object : Charge {
            override fun known(micros: Long) {
                if (ticket != null) durableStore?.finish(ticket, micros, false) else record(admittedAt, micros)
            }
            override fun uncertain() {
                if (ticket != null) durableStore?.finish(ticket, null, true) else unknown(admittedAt, bound?.micros)
            }
            override fun notCharged() {
                if (ticket != null) durableStore?.finish(ticket, null, false)
            }
        }
        var streaming = false
        try {
            val audit = chain.request().tag(AuditPaidCalls::class.java)
            val permit = try { audit?.beforeDispatch(SpendMeter.DEEPSEEK) } catch (e: Exception) {
                charge.notCharged()
                throw e
            }
            var actual: Long? = null
            var wireError: String? = "NETWORK"
            val trace = chain.request().tag(TraceRuntime.TransportEvidence::class.java)
            try {
                val response = proceed(chain, charge)
                wireError = wireError(response.code)
                streaming = response.isSuccessful && StreamUsageTap.isStream(response)
                if (streaming) return tapped(response, charge, arrived)
                if (response.isSuccessful) actual = settle(response, charge)
                else if (response.code >= SERVER_ERROR) charge.uncertain() else charge.notCharged()
                return response
            } finally {
                trace?.finish(actual, wireError)
                if (permit != null) checkNotNull(audit).afterDispatch(permit, actual)
            }
        } finally {
            if (!streaming) arrived()
        }
    }

    private interface Charge {
        fun known(micros: Long)
        fun uncertain()
        fun notCharged()
    }

    /** Under a budget a request leaves only when the most it can cost still fits, beside everything before it. */
    private fun requireBudget(status: SpendMeter.Status, onTheWay: Long, unknownInFlight: Boolean, mine: SpendBound?) {
        // A request without a bound is told like a month without one: nobody can say whether it fits.
        val now = status.let { if (mine == null || unknownInFlight) it.copy(unknownMonth = true, atMost = null) else it }
        requireValidAccounting(now)
        val budget = now.budget ?: throw SpendMeter.BudgetReached(SpendMeter.DEEPSEEK, reachedText(now))
        val needed = maxOf(mine?.micros ?: 1L, 1L)
        val total = listOf(now.month, now.atMost ?: 0L, onTheWay, needed)
            .fold(java.math.BigInteger.ZERO) { sum, value -> sum + java.math.BigInteger.valueOf(value) }
        if (now.beyondCounting || total > java.math.BigInteger.valueOf(budget))
            throw SpendMeter.BudgetReached(SpendMeter.DEEPSEEK, reachedText(now))
    }

    private fun requireValidAccounting(status: SpendMeter.Status) {
        if (status.accountingInvalid || status.day < 0 || status.month < 0 || (status.atMost ?: 0) < 0)
            throw SpendMeter.BudgetReached(SpendMeter.DEEPSEEK, "Local usage accounting is invalid; paid requests are blocked.")
        if (status.budgetSaveFailed)
            throw SpendMeter.BudgetReached(SpendMeter.DEEPSEEK, "Budget was not saved; paid requests are blocked until it is saved.")
    }

    private fun proceed(chain: Interceptor.Chain, charge: Charge): Response = try {
        chain.proceed(chain.request())
    } catch (e: IOException) {
        if (!neverLeft(e)) charge.uncertain() else charge.notCharged()
        throw e
    }

    /** Null when the reply does not say what it cost. */
    private fun settle(response: Response, charge: Charge): Long? {
        val body = runCatching { response.peekBody(PEEK_BYTES).string() }.getOrNull()
        val micros = body?.let(::cost)?.micros
        if (micros == null) charge.uncertain() else charge.known(micros)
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

    /** A streamed reply is metered when its stream ends (or is cut), never by buffering it first. */
    private fun tapped(response: Response, charge: Charge, arrived: () -> Unit): Response {
        val body = response.body ?: return response.also { charge.uncertain(); arrived() }
        val tap = StreamUsageTap(body) { line ->
            val micros = line?.let(::cost)?.micros
            if (micros == null) charge.uncertain() else charge.known(micros)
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
