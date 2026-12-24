package org.ecangi.agent.iaaa.provider

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import okhttp3.OkHttpClient
import org.ecangi.agent.R
import org.ecangi.agent.iaaa.LLMProvider
import org.ecangi.agent.iaaa.ModelTurn
import org.ecangi.agent.iaaa.ProviderFailure
import org.ecangi.agent.iaaa.screen.ScreenPolicy
import org.ecangi.agent.iaaa.spend.SpendMeter
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant

private const val HTTP_NOT_FOUND = 404
private const val HTTP_UNAUTHORIZED = 401
private const val NANOS_PER_MILLI = 1_000_000L

/** Registry runtime uses the existing compatible transport, examiner, meter, and owner Stop guard. */
internal object DynamicProviderRuntime {
    fun account(profile: DynamicProviderRegistry.Profile) = "dynamic_provider_${profile.id}"

    fun candidates(context: Context, policy: FreeProviderPolicy): List<FreeFirstRoute.Candidate> {
        val registry = DynamicProviderRegistry(context)
        val store = SpendMeter.Store(context)
        val stopGeneration = ScreenPolicy.stops
        val policyGeneration = policy.generation
        return registry.list().filter { it.eligible }.sortedBy { it.health.score }.map { profile ->
            val authorized = { policy.enabled && policy.generation == policyGeneration && registry.current(profile) &&
                !ScreenPolicy.stopped.get() && ScreenPolicy.stops == stopGeneration }
            val ready = { authorized() && (registry.get(profile.id)?.health?.available(System.currentTimeMillis(
                )) == true) }
            val guard = {
                if (ScreenPolicy.stopped.get() || ScreenPolicy.stops != stopGeneration)
                    throw CancellationException("Stopped by the owner")
                if (!policy.enabled || policy.generation != policyGeneration || !registry.current(
                    profile)) throw ProviderFailure.Unavailable("Provider changed or disabled.")
            }
            val adapter = adapter(context, registry, profile, store, guard)
            FreeFirstRoute.Candidate(profile.model.name + " / " + profile.model.model, ready,
                adapter, FreeFirstRoute.Routing(profile.model.fingerprint(profile.credential),
                    paid = profile.billing != DynamicProviderRegistry.Billing.FREE, dynamic = true, rank = profile
                        .health.score,
                    quotaGroup = FreeQuotaEvidence.group(profile.model, profile.credential)), authorized = authorized,
                fits = { messages, tools, choice -> profile.model.contextLimit?.let { limit ->
                    OpenAiCompatibleProvider.body(profile.model.model, messages, tools, choice)
                        .toString().toByteArray(Charsets.UTF_8).size < limit
                } ?: true })
        }
    }

    suspend fun verifyFree(context: Context, draft: DynamicProviderRegistry.Profile): DynamicProviderRegistry.Profile? {
        val registry = DynamicProviderRegistry(context)
        val generation = ScreenPolicy.stops
        val current = {
            if (ScreenPolicy.stopped.get() || ScreenPolicy.stops != generation) throw CancellationException("Stopped")
            if (!registry.current(draft)) throw ProviderFailure.Unavailable("Provider changed.")
        }
        if (!draft.canVerifyFree) return null
        val client = OkHttpClient.Builder().addNetworkInterceptor { chain -> current(); chain.proceed(chain.request()) }
            .build()
        return TrustedFreeContract.Evidence.verify(draft.model, draft.credential, client, current)?.let { evidence ->
            currentCoroutineContext().ensureActive()
            synchronized(ScreenPolicy) { current(); registry.verifyCatalog(draft, evidence) }
        }
    }

    /** Qualification is synthetic, and may only use a verified zero-price or explicitly authorized paid profile. */
    suspend fun examine(context: Context, draft: DynamicProviderRegistry.Profile): ModelExam.Result {
        val registry = DynamicProviderRegistry(context)
        val stopGeneration = ScreenPolicy.stops
        val current = {
            if (ScreenPolicy.stopped.get() || ScreenPolicy.stops != stopGeneration)
                throw CancellationException("Stopped by the owner")
            if (!registry.current(draft) || !draft.canExamine) throw ProviderFailure.Unavailable(
                "Provider changed or not authorized.")
        }
        current()
        val provider = adapter(context, registry, draft, SpendMeter.Store(context), current)
        val receipt = "R" + java.util.UUID.randomUUID().toString().substringBefore('-')
        val result = ModelExam.run(provider, receipt)
        if (result != ModelExam.Result.PASSED) return result
        val french = provider.complete(JSONArray().put(JSONObject().put("role", "user")
            .put("content", "Répondez uniquement : Bonjour, reçu $receipt")), JSONArray(), "none")
        currentCoroutineContext().ensureActive()
        current()
        return if (french.content?.trim() == "Bonjour, reçu $receipt" && french.toolCalls.isEmpty())
            ModelExam.Result.PASSED else ModelExam.Result.WRONG_ANSWER
    }

    internal fun transport(profile: DynamicProviderRegistry.Profile, meter: ModelMeter,
                           client: OkHttpClient, current: () -> Unit): LLMProvider {
        if (!profile.canExamine) throw ProviderFailure.Unavailable("Provider cost or authorization is unverified.")
        val free = profile.billing == DynamicProviderRegistry.Billing.FREE
        val adapter = OpenAiCompatibleProvider(profile.model, profile.credential, meter, client,
            OpenAiCompatibleProvider.BillingGuard(freeOnly = free, strictDynamic = true, catalogFree = profile
                .catalogFree), requireCurrent = current)
        return if (free) FreeProviderRuntime.withRouterQuota(adapter, profile.credential, client, current) else adapter
    }

    private fun adapter(context: Context, registry: DynamicProviderRegistry, profile: DynamicProviderRegistry.Profile,
                        store: SpendMeter.Store, current: () -> Unit): LLMProvider {
        val account = account(profile)
        val free = profile.billing == DynamicProviderRegistry.Billing.FREE
        val group = FreeQuotaEvidence.group(profile.model, profile.credential)
        // Preserve the owner's existing shared backup-model budget; additionally record actual per-profile usage.
        val aggregate = BackupMind.meter(store, { context.getString(R.string.independence_unknown_spend) },
            { status -> context.getString(R.string.spend_budget_reached, profile.model.name,
                SpendMeter.usd(status.month), SpendMeter.usd(status.budget ?: 0)) })
        val counted = object : ModelMeter by aggregate {
            override fun before() {
                if (!free && store.status(SpendMeter.BACKUP).budget != null)
                    throw SpendMeter.BudgetReached(SpendMeter.BACKUP,
                        context.getString(R.string.independence_unknown_spend))
                if (!free) aggregate.before()
            }
            override fun after(micros: Long?) {
                aggregate.after(micros)
                store.record(account, Instant.now(), micros)
                if (free) store.record(group, Instant.now(), micros)
            }
        }
        val meter = if (free) FreeProviderRuntime.freeMeter(counted,
            { store.status(account).month > 0 || store.status(group).month > 0 }, { context.getString(R.string
                .free_first_cost_unverified) },
            FreeProviderRuntime.admissionFor(group)) else counted
        val client = OkHttpClient.Builder().addNetworkInterceptor { chain -> current(); chain.proceed(chain.request()) }
            .build()
        val model = transport(profile, meter, client, current)
        return object : LLMProvider {
            override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
                val start = System.nanoTime()
                current()
                return runCatching {
                    model.complete(messages, tools, toolChoice).also {
                        current()
                        registry.observe(profile) { it.succeeded((System.nanoTime() - start) / NANOS_PER_MILLI) }
                    }
                }.getOrElse { failure ->
                    when (failure) {
                        is ProviderNotDispatched -> registry.observe(profile) { it.failed(System.currentTimeMillis(),
                            false) }
                        is CompatibleHttpError -> registry.observe(profile) {
                            it.failed(System.currentTimeMillis(), failure.dailyQuotaExhausted,
                                permanent = failure.code in setOf(HTTP_UNAUTHORIZED, HTTP_NOT_FOUND) && failure
                                    .definiteRejected)
                        }
                        else -> Unit
                    }
                    throw failure
                }
            }
        }
    }
}
