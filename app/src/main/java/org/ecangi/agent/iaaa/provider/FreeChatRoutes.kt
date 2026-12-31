package org.ecangi.agent.iaaa.provider

import android.content.Context
import org.ecangi.agent.R
import org.ecangi.agent.iaaa.ProviderFailure

/** The free services of one message, in the order the owner chose. Each needs his consent for his conversation. */
internal object FreeChatRoutes {
    fun route(context: Context): FreeFirstRoute {
        val policy = FreeProviderPolicy(context)
        val mode = policy.mode
        val unavailable = { context.getString(R.string.free_first_unavailable) }
        val enabled = current(policy, unavailable) { mode == ProviderMode.FREE_ONLY || policy.enabled }
        return FreeFirstRoute(enabled, { mode == ProviderMode.FREE_FIRST && policy.paidAllowed },
            { slots(context, enabled, unavailable) }, unavailable, dynamicCandidates = {
                DynamicProviderRuntime.candidates(context, policy).filter { !it.paid || mode != ProviderMode.FREE_ONLY }
            })
    }

    /** Null unless his paid primary leads and free services may follow it. */
    fun paidFirst(context: Context): PaidFirstRoute? = following(context, setOf(ProviderMode.AUTO))

    /** For work that has no chat: the free services he allowed, also when he wants nothing but them. */
    fun unattended(context: Context): PaidFirstRoute? =
        following(context, setOf(ProviderMode.AUTO, ProviderMode.FREE_ONLY))

    private fun following(context: Context, modes: Set<ProviderMode>): PaidFirstRoute? {
        val policy = FreeProviderPolicy(context)
        val unavailable = { context.getString(R.string.free_first_unavailable) }
        val enabled = current(policy, unavailable) { policy.mode in modes }
        return if (policy.mode !in modes) null else PaidFirstRoute(enabled, {
            // Beside his paid primary no other paid service is asked on its own.
            (DynamicProviderRuntime.candidates(context, policy) + slots(context, enabled, unavailable))
                .filterNot { it.paid }.distinctBy { it.id }
        }, unavailable, PrimaryRest.shared)
    }

    /** The settings this message began with; a change of them ends its work with free services. */
    private fun current(policy: FreeProviderPolicy, unavailable: () -> String,
                        allowed: () -> Boolean): () -> Boolean {
        val generation = policy.generation
        return {
            if (generation != policy.generation) throw ProviderFailure.Unavailable(unavailable())
            allowed()
        }
    }

    private fun slots(context: Context, enabled: () -> Boolean, unavailable: () -> String):
        List<FreeFirstRoute.Candidate> {
        val profiles = FreeProviderProfiles(context)
        return FreeProviderSlot.entries.mapNotNull { profiles.read(it) }.filter { it.eligibleForPrivateContext }
            .map { profile ->
                val ready = { enabled() && profiles.current(profile) }
                val current = { if (!ready()) throw ProviderFailure.Unavailable(unavailable()) }
                FreeFirstRoute.Candidate(profile.slot.label + " / " + profile.model.model, ready,
                    FreeProviderRuntime.provider(context, profile, current),
                    FreeFirstRoute.Routing(profile.model.fingerprint(profile.credential),
                        quotaGroup = FreeQuotaEvidence.group(profile.model, profile.credential)))
            }
    }
}
