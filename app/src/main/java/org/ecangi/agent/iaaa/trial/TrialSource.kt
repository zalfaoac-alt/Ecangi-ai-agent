package org.ecangi.agent.iaaa.trial

import android.content.Context
import org.ecangi.agent.GroqKeyStore
import org.ecangi.agent.iaaa.LLMProvider
import org.ecangi.agent.iaaa.ModelProviderFactory
import org.ecangi.agent.iaaa.provider.DynamicProviderRegistry
import org.ecangi.agent.iaaa.provider.DynamicProviderRuntime
import org.ecangi.agent.iaaa.provider.FreeProviderPolicy
import org.ecangi.agent.iaaa.provider.FreeProviderProfile
import org.ecangi.agent.iaaa.provider.FreeProviderProfiles
import org.ecangi.agent.iaaa.provider.FreeProviderRuntime
import org.ecangi.agent.iaaa.provider.FreeProviderSlot
import org.ecangi.agent.iaaa.provider.ModelExam
import org.ecangi.agent.iaaa.provider.ProviderCatalog
import org.ecangi.agent.iaaa.provider.ProviderMode
import org.ecangi.agent.iaaa.provider.list
import org.ecangi.agent.iaaa.spend.SpendMeter

/**
 * The models that can be tried with what he has already set up: free ones of his OpenRouter key, and the services he
 * added.
 */
internal interface TrialSource {
    /** [spent]: what the phone counted for it this month. */
    class Candidate(val id: String, val free: Boolean, val note: String, val mind: () -> LLMProvider, val spent: () ->
        Long?,
                    /**
                     * Puts it to work after his yes; null when it is, otherwise why not. [first]: before the paid one.
                     */
                    val adopt: suspend (first: Boolean) -> String?)

    /** Null when the service could not be read. */
    suspend fun candidates(): List<Candidate>?
    /** Names his own paid service offers now; they cost money, so he adds them himself. */
    suspend fun paidNames(): List<String>
    fun present(): Candidate
    /** Names already seen, and the names now seen. */
    fun seen(): Set<String>
    fun see(all: Set<String>)
}

internal class PhoneTrialSource(private val app: Context, private val catalog: ProviderCatalog =
    ProviderCatalog()) : TrialSource {
    private val profiles = FreeProviderProfiles(app)
    private val registry = DynamicProviderRegistry(app)
    private val store = SpendMeter.Store(app)
    private val prefs get() = app.getSharedPreferences("eagle_proactive", Context.MODE_PRIVATE)

    override suspend fun candidates(): List<TrialSource.Candidate>? {
        val own = registry.list().filter { it.canExamine }
        val key = profiles.read(SLOT)?.credential ?: own.firstOrNull { it.model.isOpenRouter }?.credential
        val address = SLOT.endpoint()
        val free = if (key == null || address == null) emptyList() else try {
            catalog.discoverFree(address, key).filter { it.keepsNothing != false }.mapNotNull {
                FreeProviderProfile.draft(SLOT, "", it.id, key, true) }
        } catch (_: java.io.IOException) { if (own.isEmpty()) return null else emptyList() }
        return free.map(::free) + own.map(::own)
    }

    private fun free(draft: FreeProviderProfile) = TrialSource.Candidate(
        draft.model.model, true, "free model of his OpenRouter key",
        { FreeProviderRuntime.provider(app, draft) {} }, { 0L }, { first ->
            val tested = FreeProviderRuntime.examine(app, draft)
            val passed = tested.profile
            if (passed == null) "the check before use ended with ${tested.result}" else {
                profiles.save(passed.withPrivateConsent(true))
                lead(first)
                null
            }
        })

    private fun own(profile: DynamicProviderRegistry.Profile): TrialSource.Candidate {
        val free = profile.billing == DynamicProviderRegistry.Billing.FREE
        return TrialSource.Candidate(profile.model.name + " / " + profile.model.model, free, "service he added himself",
            { DynamicProviderRuntime.examinee(app, profile) },
            { store.status(DynamicProviderRuntime.account(profile)).month }, { first ->
                val result = DynamicProviderRuntime.examine(app, profile)
                when {
                    result != ModelExam.Result.PASSED -> "the check before use ended with $result"
                    registry.qualify(profile, result, share = true) == null -> "his settings for it changed meanwhile"
                    else -> { lead(first); null }
                }
            })
    }

    /** Free services lead only when he asked for it; his paid one, if it answered until now, stays behind them. */
    private fun lead(first: Boolean) {
        val policy = FreeProviderPolicy(app)
        if (!first || policy.mode == ProviderMode.FREE_ONLY) return
        runCatching { policy.allowPaid(true) }   // no paid key: nothing to keep behind
        policy.choose(ProviderMode.FREE_FIRST)
    }

    override suspend fun paidNames(): List<String> = runCatching {
        val key = GroqKeyStore(app, SpendMeter.DEEPSEEK).read()
        if (key.isBlank()) emptyList() else catalog.discover(DEEPSEEK, key).map { it.id }
    }.getOrElse { if (it is kotlinx.coroutines.CancellationException) throw it else emptyList() }

    override fun present(): TrialSource.Candidate {
        val freeOnly = FreeProviderPolicy(app).mode == ProviderMode.FREE_ONLY
        // His chosen mind alone: with the others behind it, another model could answer in its place and take its marks.
        return TrialSource.Candidate(ModelProviderFactory.mind(app), freeOnly, "answers him now",
            { if (freeOnly) ModelProviderFactory.create(app, freeFirstChat = true) else
                ModelProviderFactory.primary(app) },
            { if (freeOnly) 0L else store.status(
                if (ModelProviderFactory.primaryId(app) == ModelProviderFactory.PRIMARY_PROVIDER_ID)
                SpendMeter.DEEPSEEK else SpendMeter.BACKUP).month }, { null })
    }

    override fun seen(): Set<String> = prefs.getString(SEEN, "").orEmpty().lines().filterTo(LinkedHashSet()) {
        it.isNotBlank() }
    override fun see(all: Set<String>) { prefs.edit().putString(SEEN, (seen() + all).joinToString("\n")).apply() }

    private companion object {
        val SLOT = FreeProviderSlot.OPEN_ROUTER
        const val DEEPSEEK = "https://api.deepseek.com"
        const val SEEN = "models_seen"
    }
}
