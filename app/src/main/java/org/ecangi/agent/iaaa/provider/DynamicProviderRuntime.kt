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
import org.ecangi.agent.iaaa.ask
import org.ecangi.agent.iaaa.screen.ScreenPolicy
import org.ecangi.agent.iaaa.spend.SpendMeter
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException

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
            val authorized = { policy.freeUsable && policy.generation == policyGeneration &&
                registry.current(profile) && !ScreenPolicy.stopped.get() && ScreenPolicy.stops == stopGeneration }
            // A free account that reported a charge stands aside this month; it does not end the conversation.
            val ready = { authorized() && !charged(store, profile) &&
                registry.get(profile.id)?.health?.available(System.currentTimeMillis()) == true }
            val guard = {
                if (ScreenPolicy.stopped.get() || ScreenPolicy.stops != stopGeneration)
                    throw CancellationException("Stopped by the owner")
                if (!policy.freeUsable || policy.generation != policyGeneration || !registry.current(
                    profile)) throw ProviderFailure.Unavailable("Provider changed or disabled.")
            }
            val adapter = adapter(context, registry, profile, store, guard)
            FreeFirstRoute.Candidate(profile.model.name + " / " + profile.model.model, ready,
                adapter, FreeFirstRoute.Routing(profile.model.fingerprint(profile.credential),
                    paid = profile.billing != DynamicProviderRegistry.Billing.FREE, dynamic = true, rank = profile
                        .health.score,
                    quotaGroup = FreeQuotaEvidence.group(profile.model, profile.credential)), authorized = authorized,
                fits = { messages, tools, choice -> profile.model.contextLimit?.let { limit ->
                    ProviderTurn.tokens(
                        OpenAiCompatibleProvider.body(profile.model.model, messages, tools, choice)) < limit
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
        val client = ProviderWire.client(current)
        return TrustedFreeContract.Evidence.verify(draft.model, draft.credential, client, current)?.let { evidence ->
            currentCoroutineContext().ensureActive()
            synchronized(ScreenPolicy) { current(); registry.verifyCatalog(draft, evidence) }
        }
    }

    private fun whileUnchanged(registry: DynamicProviderRegistry, draft: DynamicProviderRegistry.Profile): () -> Unit {
        val stopGeneration = ScreenPolicy.stops
        return {
            if (ScreenPolicy.stopped.get() || ScreenPolicy.stops != stopGeneration)
                throw CancellationException("Stopped by the owner")
            if (!registry.current(draft) || !draft.canExamine) throw ProviderFailure.Unavailable(
                "Provider changed or not authorized.")
        }
    }

    /** The service itself, to be asked invented questions only, until he stops it or changes its settings. */
    fun examinee(context: Context, draft: DynamicProviderRegistry.Profile): LLMProvider {
        val registry = DynamicProviderRegistry(context)
        return adapter(context, registry, draft, SpendMeter.Store(context), whileUnchanged(registry, draft))
    }

    /** Qualification is synthetic, and may only use a verified zero-price or explicitly authorized paid profile. */
    suspend fun examine(context: Context, draft: DynamicProviderRegistry.Profile): ModelExam.Result {
        val current = whileUnchanged(DynamicProviderRegistry(context), draft)
        current()
        val provider = examinee(context, draft)
        val receipt = "R" + java.util.UUID.randomUUID().toString().substringBefore('-')
        val result = ModelExam.run(provider, receipt)
        if (result != ModelExam.Result.PASSED) return result
        val french = provider.ask(JSONArray().put(JSONObject().put("role", "user")
            .put("content", "Répondez uniquement : Bonjour, reçu $receipt")))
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

    private fun charged(store: SpendMeter.Store, profile: DynamicProviderRegistry.Profile): Boolean =
        profile.billing == DynamicProviderRegistry.Billing.FREE && (store.status(account(profile)).month > 0 ||
            store.status(FreeQuotaEvidence.group(profile.model, profile.credential)).month > 0)

    /** Only a failure of the service itself makes it rest: not Stop, not a lost network, not a request too large. */
    private fun remember(registry: DynamicProviderRegistry, profile: DynamicProviderRegistry.Profile, e: Throwable) {
        val http = e as? CompatibleHttpError
        val service = http != null || e is ProviderNotDispatched ||
            e is IOException && e !is ProviderFailure.Unavailable
        if (service) registry.observe(profile) {
            it.failed(System.currentTimeMillis(), http?.dailyQuotaExhausted == true, permanent =
                http?.code in setOf(HTTP_UNAUTHORIZED, HTTP_NOT_FOUND) && http?.definiteRejected == true)
        }
    }

    private fun adapter(context: Context, registry: DynamicProviderRegistry, profile: DynamicProviderRegistry.Profile,
                        store: SpendMeter.Store, current: () -> Unit): LLMProvider {
        val account = account(profile)
        val free = profile.billing == DynamicProviderRegistry.Billing.FREE
        val group = FreeQuotaEvidence.group(profile.model, profile.credential)
        // Preserve the owner's existing shared backup-model budget; additionally record actual per-profile usage.
        val aggregate = BackupMind.meter(store, { context.getString(R.string.independence_unknown_spend) },
            { status -> org.ecangi.agent.iaaa.spend.SpendText.closed(context, profile.model.name, status) },
            paid = !free)
        val admission = object : ModelMeter by aggregate {
            // At the prices he entered each request has a known most, which must fit in his budget before it leaves.
            override fun before() { if (!free) aggregate.before() }
        }
        val counted = MirroredModelMeter(admission, store, listOf(account) + if (free) listOf(group) else emptyList())
        val meter = if (free) FreeProviderRuntime.freeMeter(counted,
            { charged(store, profile) }, { context.getString(R.string
                .free_first_cost_unverified) },
            FreeProviderRuntime.admissionFor(group)) else counted
        val client = ProviderWire.client(current)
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
                    val offline = ProviderWire.offline(context, failure)
                    if (!offline) remember(registry, profile, failure)
                    throw ProviderWire.meaning(offline, free, failure)
                }
            }
        }
    }
}
