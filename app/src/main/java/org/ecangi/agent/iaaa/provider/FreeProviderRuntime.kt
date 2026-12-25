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
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

private const val BYTE_MASK = 255
private const val HTTP_RATE_LIMIT = 429
private const val QUOTA_RESPONSE_LIMIT_PLUS_ONE = 65537L
private const val QUOTA_TIMEOUT_SECONDS = 10L

/** Preferences are device-bound as with the existing backup model; credentials live in encrypted records. */
internal class FreeProviderPolicy(internal val prefs: android.content.SharedPreferences,
                                  private val identity: () -> String) {
    constructor(context: Context) : this(
        context.applicationContext.getSharedPreferences("eagle_backup_model", Context.MODE_PRIVATE),
        { paidIdentity(context) })
    val generation get() = prefs.getLong("free_first_generation", 0L)
    val enabled: Boolean get() = prefs.getBoolean("free_first", false)
    val paidAllowed: Boolean get() = prefs.getString("free_paid_identity", "")?.let {
        it.isNotBlank() && it == paidIdentity()
    } == true

    fun enable(on: Boolean) = synchronized(lock) {
        if (enabled != on) check(prefs.edit().putBoolean("free_first", on)
            .putLong("free_first_generation", generation + 1).commit())
    }

    fun allowPaid(on: Boolean) = synchronized(lock) {
        val value = if (on) paidIdentity() else ""
        check(!on || value.isNotBlank())
        if (prefs.getString("free_paid_identity", "") != value)
            check(prefs.edit().putString("free_paid_identity", value)
                .putLong("free_first_generation", generation + 1).commit())
    }
    internal fun paidIdentity(): String = identity()

    companion object {
      private val lock = Any()
      /** Consent cannot silently move to a different configured primary or changed key. */
      private fun paidIdentity(context: Context): String {
        val identity = ModelProviderFactory.primaryId(context)
        if (identity != ModelProviderFactory.PRIMARY_PROVIDER_ID) return configuredIdentity(context)
        val key = runCatching { GroqKeyStore(context, "deepseek").read() }.getOrDefault("")
        return if (key.isBlank()) "" else identity + ":" + MessageDigest.getInstance("SHA-256")
            .digest(key.toByteArray()).joinToString("") { "%02x".format(it.toInt() and BYTE_MASK) }
      }

      private fun configuredIdentity(context: Context): String {
          val store = BackupModel.Store(context)
          val model = store.read() ?: return ""
          val secret = store.key()
          return if (model.main && model.accepted(secret))
              model.fingerprint(secret) + ":" + model.prices.input + ":" + model.prices.output else ""
      }
    }
}

internal object FreeProviderRuntime {
    internal fun supportsFreeRequest(profile: FreeProviderProfile): Boolean =
        profile.slot.zeroPriceRequestSupported && profile.slot.valid(profile.model)

    /** Keep the existing ledger and stop the next request if a provider reported any charge. */
    private val freeAdmissions = java.util.concurrent.ConcurrentHashMap<String, Mutex>()
    internal fun admissionFor(identity: String): Mutex = freeAdmissions.computeIfAbsent(identity) { Mutex() }
    internal fun freeMeter(counted: ModelMeter, hasReportedCharge: () -> Boolean,
                           unavailable: () -> String, gate: Mutex = Mutex()): ModelMeter =
                               object : ModelMeter by counted {
        override suspend fun <T> admit(block: suspend () -> T): T = gate.withLock { counted.admit(block) }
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
        val group = FreeQuotaEvidence.group(profile.model, profile.credential)
        val shared = object : ModelMeter by counted {
            override fun after(micros: Long?) { counted.after(micros); store.record(group, java.time.Instant.now(),
                micros) }
        }
        val meter = freeMeter(shared, { store.status(profile.slot.storage).month > 0 || store.status(group).month > 0 },
            { context.getString(R.string.free_first_cost_unverified) }, admissionFor(group))
        val client = ProviderWire.client(current)
        val model = OpenAiCompatibleProvider(profile.model, profile.credential, meter, client, OpenAiCompatibleProvider
            .BillingGuard(freeOnly = true, strictDynamic = true), requireCurrent = current)
        val quota = if (profile.slot != FreeProviderSlot.OPEN_ROUTER) model else
            withRouterQuota(model, profile.credential, client, current)
        return object : LLMProvider {
            override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn =
                runCatching { quota.complete(messages, tools, toolChoice) }
                    .getOrElse { throw ProviderWire.meaning(ProviderWire.offline(context, it), free = true, it) }
        }
    }

    internal fun withRouterQuota(model: LLMProvider, credential: String, client: OkHttpClient,
                                 current: () -> Unit): LLMProvider = object : LLMProvider {
            override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
                try { return model.complete(messages, tools, toolChoice) }
                catch (e: CompatibleHttpError) {
                    if (!e.definiteQuotaRejection || e.code != HTTP_RATE_LIMIT) throw e
                    // Read-only account counter with this same key; no inference and no user content.
                    current()
                    val daily = readRouterQuota(credential, client, current)?.remaining == 0
                    current()
                    throw CompatibleHttpError(e.code, true, daily).apply { initCause(e) }
                }
            }
        }

    /** Documented read-only key endpoint; no prompt, inference, paid probe or redirects. */
    internal suspend fun readRouterQuota(credential: String, client: OkHttpClient,
                                         current: () -> Unit): FreeQuotaEvidence.Counter? {
        current()
        val request = Request.Builder().url("https://openrouter.ai/api/v1/key")
            .header("Authorization", "Bearer $credential").get().build()
        val counter = try {
            client.newBuilder().followRedirects(false).followSslRedirects(false)
                .retryOnConnectionFailure(false).callTimeout(QUOTA_TIMEOUT_SECONDS, java.util.concurrent.TimeUnit
                    .SECONDS)
                .build().awaitCancellable(request) { response ->
                    val source = response.body?.source()
                    if (!response.isSuccessful || source == null || source.request(QUOTA_RESPONSE_LIMIT_PLUS_ONE)) null
                    else FreeQuotaEvidence.openRouterCounter(source.readUtf8())
                }
        } catch (cancel: kotlinx.coroutines.CancellationException) { throw cancel }
        catch (_: Exception) { null }
        current()
        return counter
    }

    fun route(context: Context): FreeFirstRoute {
        val policy = FreeProviderPolicy(context)
        val profiles = FreeProviderProfiles(context)
        val unavailable = { context.getString(R.string.free_first_unavailable) }
        val generation = policy.generation
        val enabled = {
            if (generation != policy.generation) throw ProviderFailure.Unavailable(unavailable())
            policy.enabled
        }
        return FreeFirstRoute(enabled, { policy.paidAllowed }, {
            FreeProviderSlot.entries.mapNotNull { slot ->
                val profile = profiles.read(slot)?.takeIf { it.eligibleForPrivateContext } ?: return@mapNotNull null
                val ready = { enabled() && profiles.current(profile) }
                FreeFirstRoute.Candidate(slot.label + " / " + profile.model.model, ready,
                    provider(context, profile) { if (!ready()) throw ProviderFailure.Unavailable(unavailable()) },
                    FreeFirstRoute.Routing(profile.model.fingerprint(profile.credential),
                        quotaGroup = FreeQuotaEvidence.group(profile.model, profile.credential)))
            }
        }, unavailable, dynamicCandidates = { DynamicProviderRuntime.candidates(context, policy) })
    }

    fun paidProvider(context: Context): LLMProvider {
        val policy = FreeProviderPolicy(context)
        val identity = policy.paidIdentity()
        val generation = policy.generation
        return ModelProviderFactory.primary(context, wireGuard = okhttp3.Interceptor { chain ->
            val consentCurrent = policy.enabled && policy.paidAllowed
            if (!consentCurrent || identity != policy.paidIdentity() || generation != policy.generation)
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
        return if (result == ModelExam.Result.PASSED) finishExamination(probe, receipt, draft, result) else null
    }

    private suspend fun finishExamination(probe: LLMProvider, receipt: String, draft: FreeProviderProfile,
                                          result: ModelExam.Result): FreeProviderProfile? {
        val french = probe.complete(JSONArray().put(JSONObject().put("role", "user")
            .put("content", "Répondez uniquement : Bonjour, reçu $receipt")), JSONArray(), "none")
        return if (french.content?.trim() == "Bonjour, reçu $receipt" && french.toolCalls.isEmpty()) {
            currentCoroutineContext().ensureActive()
            draft.examined(result)
        } else null
    }
}
