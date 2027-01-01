package org.ecangi.agent.iaaa.overnight

import okhttp3.Interceptor
import okio.Buffer
import org.ecangi.agent.iaaa.GeminiFallbackProvider
import org.ecangi.agent.iaaa.LLMProvider
import org.ecangi.agent.iaaa.ModelTurn
import org.ecangi.agent.iaaa.ProviderFailure
import org.ecangi.agent.iaaa.spend.SpendInterceptor
import org.ecangi.agent.iaaa.spend.SpendMeter
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException

/** Every unattended model dispatch keeps the owner's queued provider, a known price and any budget he set. */
internal class OvernightAuthorization(
    private val queuedProvider: () -> String?,
    private val currentProvider: () -> String,
    private val budget: (String) -> SpendMeter.Status,
    private val active: () -> Boolean,
    private val prices: Prices = DEEPSEEK_PRICES,
) {
    /** Whether a model's price is known before it is asked, and what one reply body cost (null = unknown). */
    class Prices(val known: (String) -> Boolean, val cost: (String) -> Long?)

    class Refused(val code: String) : ProviderFailure.Unavailable(code)

    fun requireAuthorized(): String {
        val provider = currentProvider()
        val error = when {
            !active() -> Refused(INACTIVE)
            !supported(provider) || queuedProvider() != provider -> Refused(REAUTHORIZE)
            else -> budgetError(provider)
        }
        if (error != null) throw error
        return provider
    }

    /** Stop, the switch and the lease hold for a free service too, and so does the mind he queued it for. */
    fun requireRunning() {
        val provider = currentProvider()
        if (!active()) throw Refused(INACTIVE)
        if (!supported(provider) || queuedProvider() != provider) throw Refused(REAUTHORIZE)
    }

    private fun budgetError(provider: String): ProviderFailure.Unavailable? {
        val meter = budget(provider)
        // Without his budget no paid request leaves. A budget must be enforceable, so unknown usage under it refuses.
        val known = meter.budget == null || (!meter.unknownMonth && !meter.unknownToday)
        val valid = meter.month >= 0 && meter.day >= 0
        return when {
            !known || !valid -> Refused(UNKNOWN_BUDGET)
            meter.closed -> SpendMeter.BudgetReached(provider, "The owner's chosen provider budget was reached.")
            else -> null
        }
    }

    /** No accidental chat fallback wrapper is permitted to dispatch a secondary provider. */
    fun model(primary: LLMProvider): LLMProvider = object : LLMProvider {
        override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
            requireAuthorized()
            if (primary is GeminiFallbackProvider) throw Refused(REAUTHORIZE)
            return primary.complete(messages, tools, toolChoice)
        }
    }

    /** Recheck each wire attempt after the regular spend meter, including model-name retries. */
    fun wireGuard(recordUnknown: (String) -> Unit): Interceptor = Interceptor { chain ->
        val provider = requireAuthorized()
        val request = chain.request()
        val model = runCatching {
            val body = Buffer()
            request.body?.writeTo(body)
            JSONObject(body.readUtf8()).getString("model")
        }.getOrNull()
        if (model == null || !prices.known(model)) throw Refused(UNKNOWN_PRICE)
        val response = try { chain.proceed(request) } catch (error: IOException) {
            recordUnknown(provider)
            throw error
        }
        if (response.code >= SERVER_ERROR) recordUnknown(provider)
        response
    }

    /** Application interceptor sees decompressed replies; an unreadable or unpriced reply must stop later dispatch. */
    fun responseGuard(recordUnknown: (String) -> Unit): Interceptor = Interceptor { chain ->
        val provider = requireAuthorized()
        val response = chain.proceed(chain.request())
        if (response.isSuccessful) {
            val priced = runCatching {
                prices.cost(response.peekBody(PRICE_BODY_LIMIT).string()) != null
            }.getOrDefault(false)
            if (!priced) recordUnknown(provider)
        }
        response
    }

    companion object {
        val DEEPSEEK_PRICES = Prices({ SpendMeter.family(it) != null }) { body ->
            SpendInterceptor({ SpendMeter.Status(0, 0, false, null) }, { _, _ -> }, { "" }).cost(body)?.micros
        }
        const val REAUTHORIZE = "overnight_provider_reauthorization_required"
        const val UNKNOWN_BUDGET = "overnight_budget_unavailable"
        const val UNKNOWN_PRICE = "overnight_price_unknown"
        const val INACTIVE = "overnight_inactive"
        private const val PRICE_BODY_LIMIT = 8_000_000L
        private const val SERVER_ERROR = 500
        fun supported(provider: String) = provider == SpendMeter.DEEPSEEK ||
            provider.startsWith(SpendMeter.BACKUP + ":")
        fun needsReauthorization(code: String?) = code in setOf(REAUTHORIZE, UNKNOWN_BUDGET, UNKNOWN_PRICE)
    }
}
