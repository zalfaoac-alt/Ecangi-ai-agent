package org.ecangi.agent.iaaa.provider

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import okhttp3.Interceptor
import org.ecangi.agent.R
import org.ecangi.agent.cleanv2.tr
import org.ecangi.agent.iaaa.LLMProvider
import org.ecangi.agent.iaaa.overnight.OvernightAuthorization
import org.ecangi.agent.iaaa.spend.SpendMeter
import org.json.JSONObject
import java.time.Instant

/** Counts one provider's cost: [before] throws when the owner's budget is reached, [after] records a reply. */
interface ModelMeter {
    suspend fun <T> admit(block: suspend () -> T): T = block()
    fun before()
    /** The most the request that is about to leave can cost; throws when it does not fit in the budget. */
    fun reserve(atMost: Long) {}
    fun after(micros: Long?)

    /** One actual request attempt. Kept local to that request, never shared between concurrent calls. */
    interface Attempt {
        fun settle(micros: Long?)
        fun release()
    }

    /** Legacy/test meters retain their contract. Real meters override with a durable reservation before wire. */
    fun beginAttempt(atMost: Long, at: Instant = Instant.now()): Attempt {
        reserve(atMost)
        return object : Attempt {
            override fun settle(micros: Long?) = after(micros)
            override fun release() = Unit
        }
    }
}

/** The owner's own model once it passed its exam, with its key, its identity and its meter. */
class BackupMind internal constructor(val model: BackupModel, private val key: String) {
    val id: String get() = model.id(key)

    /** Unattended work may use it only at the prices he entered, and only the exact model he approved. */
    internal val prices = OvernightAuthorization.Prices({ it == model.model }) { body ->
        model.costMicros(JSONObject(body).optJSONObject("usage"))
    }

    /** [wireGuard] sees every request as it leaves the phone; [responseGuard] sees every reply. */
    fun provider(context: Context, wireGuard: Interceptor? = null, responseGuard: Interceptor? = null): LLMProvider {
        val current = {
            ProviderMode.requirePaidAllowed(context)
            val saved = BackupModel.Store(context)
            if (saved.read() != model || saved.key() != key) throw BoundMind.Changed()
        }
        val client = ProviderWire.builder(current).apply {
            wireGuard?.let(::addNetworkInterceptor)
            responseGuard?.let(::addInterceptor)
        }.build()
        // The unattended guard prices JSON reply bodies. Keep that approved path non-streaming.
        val wireModel = if (responseGuard != null) model.copy(stream = false) else model
        return OpenAiCompatibleProvider(wireModel, key, meter(context, model), client, requireCurrent = current)
    }

    companion object {
        fun of(context: Context): BackupMind? {
            val store = BackupModel.Store(context)
            val model = store.read()
            val key = if (model == null) "" else store.key()
            return if (model != null && model.accepted(key)) BackupMind(model, key) else null
        }

        /** Null while DeepSeek is the main mind. */
        fun main(context: Context): BackupMind? = of(context)?.takeIf { it.model.main }

        // The backup slot shares one ledger across chat, workers, and model exams.
        private val admission = BudgetAdmission()

        /** A service he entered at the price zero costs nothing, so it needs no budget. */
        fun meter(context: Context, model: BackupModel): ModelMeter = meter(SpendMeter.Store(context),
            { context.getString(R.string.independence_unknown_spend) },
            { now -> org.ecangi.agent.iaaa.spend.SpendText.closed(context, model.name, now) },
            paid = model.prices.input > 0 || model.prices.output > 0)

        internal fun meter(store: SpendMeter.Store, unknownText: () -> String,
                           reachedText: (SpendMeter.Status) -> String,
                           account: String = SpendMeter.BACKUP,
                           paid: Boolean = true): ModelMeter = object : ModelMeter {
            override suspend fun <T> admit(block: suspend () -> T): T =
                admission.run({ store.status(account).budget != null }, block)

            override fun before() {
                val now = store.status(account)
                // A reply without token counts counts as the most it can have cost; only one without a bound ends it.
                if (now.beyondCounting)
                    throw SpendMeter.BudgetReached(account, unknownText())
                if (if (paid) now.closed else now.reached) throw SpendMeter.BudgetReached(account, reachedText(now))
            }
            /** Preserve legacy validation for direct callers; the actual wire path rechecks under Store's lock. */
            override fun reserve(atMost: Long) = validate(store.status(account), atMost)

            private fun validate(now: SpendMeter.Status, atMost: Long) {
                if (paid && now.budget == null) throw SpendMeter.BudgetReached(account, reachedText(now))
                val total = listOf(now.month, now.atMost ?: 0L, atMost)
                    .fold(java.math.BigInteger.ZERO) { sum, n -> sum + java.math.BigInteger.valueOf(n) }
                if (atMost < 0 || now.accountingInvalid || now.budgetSaveFailed || now.beyondCounting ||
                    now.budget != null && total > java.math.BigInteger.valueOf(now.budget))
                    throw SpendMeter.BudgetReached(account, reachedText(now) + "\n" + tr("الباقي من الميزانية لا يكفي لهذا الطلب: قد يكلّف حتى %s.", SpendMeter.usd(atMost)))
            }
            override fun after(micros: Long?) = store.record(account, Instant.now(), micros)

            override fun beginAttempt(atMost: Long, at: Instant): ModelMeter.Attempt {
                val ticket = store.reserve(account, at, atMost) { validate(it, atMost) }
                return object : ModelMeter.Attempt {
                    override fun settle(micros: Long?) { store.finish(ticket, micros, micros == null) }
                    override fun release() { store.finish(ticket, null, false) }
                }
            }
        }

        /** Android's own check that the active network really reaches the internet. */
        fun online(context: Context): Boolean = runCatching {
            val manager = context.getSystemService(ConnectivityManager::class.java)
            manager.getNetworkCapabilities(manager.activeNetwork)
                ?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
        }.getOrDefault(false)
    }
}


/** Uncapped calls may overlap; a capped admission waits for all earlier attempts to settle.
 * No network or suspension holds the monitor; cancelled waiters never consume a slot.
 */
private class BudgetAdmission {
    private val lock = Any()
    private var inFlight = 0
    private var drained = CompletableDeferred<Unit>()

    suspend fun <T> run(capped: () -> Boolean, block: suspend () -> T): T {
        while (true) {
            currentCoroutineContext().ensureActive()
            val wait = synchronized(lock) {
                if (capped() && inFlight != 0) drained else {
                    if (inFlight == 0) drained = CompletableDeferred()
                    inFlight++
                    null
                }
            }
            if (wait == null) break
            wait.await()
        }
        try {
            currentCoroutineContext().ensureActive()
            return block()
        } finally {
            synchronized(lock) {
                inFlight--
                if (inFlight == 0) drained.complete(Unit)
            }
        }
    }
}
