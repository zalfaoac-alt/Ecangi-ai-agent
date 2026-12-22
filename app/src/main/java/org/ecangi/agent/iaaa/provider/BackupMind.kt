package org.ecangi.agent.iaaa.provider

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import org.ecangi.agent.R
import org.ecangi.agent.iaaa.LLMProvider
import org.ecangi.agent.iaaa.overnight.OvernightAuthorization
import org.ecangi.agent.iaaa.spend.SpendMeter
import org.json.JSONObject
import java.time.Instant

/** The owner's own model once it passed its exam, with its key, its identity and its meter. */
class BackupMind internal constructor(val model: BackupModel, private val key: String) {
    val id: String get() = model.id(key)

    /** Unattended work may use it only at the prices he entered, and only the exact model he approved. */
    internal val prices = OvernightAuthorization.Prices({ it == model.model }) { body ->
        model.costMicros(JSONObject(body).optJSONObject("usage"))
    }

    /** [wireGuard] sees every request as it leaves the phone; [responseGuard] sees every reply. */
    fun provider(context: Context, wireGuard: Interceptor? = null, responseGuard: Interceptor? = null): LLMProvider {
        val client = OkHttpClient.Builder().apply {
            wireGuard?.let(::addNetworkInterceptor)
            responseGuard?.let(::addInterceptor)
        }.build()
        return OpenAiCompatibleProvider(model, key, meter(context, model.name), client)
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

        fun meter(context: Context, name: String): ModelMeter = object : ModelMeter {
            private val store = SpendMeter.Store(context)
            override fun before() {
                val now = store.status(SpendMeter.BACKUP)
                if (now.reached) throw SpendMeter.BudgetReached(SpendMeter.BACKUP, context.getString(
                    R.string.spend_budget_reached, name, SpendMeter.usd(now.month), SpendMeter.usd(now.budget ?: 0)))
            }
            override fun after(micros: Long?) = store.record(SpendMeter.BACKUP, Instant.now(), micros)
        }

        /** Android's own check that the active network really reaches the internet. */
        fun online(context: Context): Boolean = runCatching {
            val manager = context.getSystemService(ConnectivityManager::class.java)
            manager.getNetworkCapabilities(manager.activeNetwork)
                ?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
        }.getOrDefault(false)
    }
}
