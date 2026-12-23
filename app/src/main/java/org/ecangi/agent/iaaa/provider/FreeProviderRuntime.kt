package org.ecangi.agent.iaaa.provider

import android.content.Context
import okhttp3.OkHttpClient
import okhttp3.Request
import org.ecangi.agent.iaaa.awaitCancellable
import org.ecangi.agent.iaaa.ModelTurn
import org.ecangi.agent.GroqKeyStore
import org.ecangi.agent.R
import org.ecangi.agent.iaaa.LLMProvider
import org.ecangi.agent.iaaa.ModelProviderFactory
import org.ecangi.agent.iaaa.ProviderFailure
import org.ecangi.agent.iaaa.spend.SpendMeter
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Preferences are device-bound as with the existing backup model; credentials live in encrypted records. */
internal class FreeProviderPolicy(private val context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("eagle_backup_model", Context.MODE_PRIVATE)
    val enabled: Boolean get() = prefs.getBoolean("free_first", false)
    val paidAllowed: Boolean get() = prefs.getString("free_paid_identity", "")?.let {
        it.isNotBlank() && it == paidIdentity()
    } == true

    fun enable(on: Boolean) {
        check(prefs.edit().putBoolean("free_first", on).commit())
    }

    fun allowPaid(on: Boolean) {
        val identity = if (on) paidIdentity() else ""
        check(!on || identity.isNotBlank())
        check(prefs.edit().putString("free_paid_identity", identity).commit())
    }

    /** Consent cannot silently move to a different configured primary or changed key. */
    internal fun paidIdentity(): String {
        val identity = ModelProviderFactory.primaryId(context)
        if (identity != ModelProviderFactory.PRIMARY_PROVIDER_ID) {
            val store = BackupModel.Store(context)
            val model = store.read() ?: return ""
            val secret = store.key()
            if (!model.main || !model.accepted(secret)) return ""
            return model.fingerprint(secret) + ":" + model.prices.input + ":" + model.prices.output
        }
        val key = runCatching { GroqKeyStore(context, "deepseek").read() }.getOrDefault("")
        if (key.isBlank()) return ""
        return identity + ":" + MessageDigest.getInstance("SHA-256").digest(key.toByteArray())
            .joinToString("") { "%02x".format(it.toInt() and 255) }
    }
}

internal object FreeProviderRuntime {
    internal fun supportsFreeRequest(profile: FreeProviderProfile): Boolean =
        profile.slot.zeroPriceRequestSupported && profile.slot.valid(profile.model)

    /** Keep the existing ledger and stop the next request if a provider reported any charge. */
    internal fun freeMeter(counted: ModelMeter, hasReportedCharge: () -> Boolean,
                           unavailable: () -> String): ModelMeter = object : ModelMeter by counted {
        override fun before() {
            if (hasReportedCharge()) throw ProviderFailure.Unavailable(unavailable())
            counted.before()
        }
    }

    fun provider(context: Context, profile: FreeProviderProfile, current: () -> Unit): LLMProvider {
        if (!supportsFreeRequest(profile))
            throw ProviderFailure.Unavailable(context.getString(R.string.free_first_cost_unverified))
        val store = SpendMeter.Store(context)
        val counted = BackupMind.meter(store, { context.getString(R.string.independence_unknown_spend) },
            { now -> context.getString(R.string.spend_budget_reached, profile.slot.label,
                SpendMeter.usd(now.month), SpendMeter.usd(now.budget ?: 0)) }, account = profile.slot.storage)
        val meter = freeMeter(counted, { store.status(profile.slot.storage).month > 0 },
            { context.getString(R.string.free_first_cost_unverified) })
        val client = OkHttpClient.Builder().addNetworkInterceptor { chain ->
            current(); chain.proceed(chain.request())
        }.build()
        val model = OpenAiCompatibleProvider(profile.model, profile.credential, meter, client, freeOnly = true, requireCurrent = current)
        return if (profile.slot != FreeProviderSlot.OPEN_ROUTER) model else object : LLMProvider {
            override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
                try { return model.complete(messages, tools, toolChoice) }
                catch (e: CompatibleHttpError) {
                    if (!e.definiteQuotaRejection || e.code != 429) throw e
                    // Read-only account counter with this same key; no inference and no user content.
                    current()
                    val request = Request.Builder().url("https://openrouter.ai/api/v1/key")
                        .header("Authorization", "Bearer ${profile.credential}").get().build()
                    val daily = try {
                        client.newBuilder().followRedirects(false).followSslRedirects(false)
                            .retryOnConnectionFailure(false).callTimeout(10, java.util.concurrent.TimeUnit.SECONDS)
                            .build().awaitCancellable(request) { response ->
                                val source = response.body?.source()
                                response.isSuccessful && source != null && !source.request(65537) &&
                                    FreeQuotaEvidence.openRouterDaily(source.readUtf8())
                            }
                    } catch (cancel: kotlinx.coroutines.CancellationException) { throw cancel }
                    catch (_: Exception) { false }
                    current()
                    throw CompatibleHttpError(e.code, true, daily)
                }
            }
        }
    }

    fun route(context: Context): FreeFirstRoute {
        val policy = FreeProviderPolicy(context)
        val profiles = FreeProviderProfiles(context)
        val unavailable = { context.getString(R.string.free_first_unavailable) }
        return FreeFirstRoute({ policy.enabled }, { policy.paidAllowed }, {
            FreeProviderSlot.entries.mapNotNull { slot ->
                val profile = profiles.read(slot)?.takeIf { it.eligibleForPrivateContext } ?: return@mapNotNull null
                val ready = { policy.enabled && profiles.current(profile) }
                FreeFirstRoute.Candidate(slot.label + " / " + profile.model.model, ready,
                    provider(context, profile) { if (!ready()) throw ProviderFailure.Unavailable(unavailable()) })
            }
        }, unavailable)
    }

    fun paidProvider(context: Context): LLMProvider {
        val policy = FreeProviderPolicy(context)
        val identity = policy.paidIdentity()
        return ModelProviderFactory.primary(context, wireGuard = okhttp3.Interceptor { chain ->
            if (!policy.enabled || !policy.paidAllowed || identity != policy.paidIdentity())
                throw ProviderFailure.Unavailable(context.getString(R.string.free_first_unavailable))
            chain.proceed(chain.request())
        })
    }

    /** Uses only synthetic text and the existing tool/Arabic test, plus a French receipt, before saving. */
    suspend fun examine(context: Context, draft: FreeProviderProfile): FreeProviderProfile? {
        if (!supportsFreeRequest(draft)) return null
        val probe = provider(context, draft) {}
        val receipt = "R" + java.util.UUID.randomUUID().toString().substringBefore('-')
        val result = ModelExam.run(probe, receipt)
        if (result != ModelExam.Result.PASSED) return null
        val french = probe.complete(JSONArray().put(JSONObject().put("role", "user")
            .put("content", "Répondez uniquement : Bonjour, reçu $receipt")), JSONArray(), "none")
        if (french.content?.trim() != "Bonjour, reçu $receipt" || french.toolCalls.isNotEmpty()) return null
        currentCoroutineContext().ensureActive()
        return draft.examined(result)
    }
}
