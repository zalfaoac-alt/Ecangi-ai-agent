package org.ecangi.agent.iaaa.provider

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.ecangi.agent.iaaa.ProviderFailure

/** Rechecks only the known no-inference key metadata contract. Unknown/paid plans are never probed. */
internal object DynamicProviderQuotaMonitor {
    suspend fun refresh(registry: DynamicProviderRegistry, enabled: () -> Boolean, stopped: () -> Boolean,
                        now: Long, read: suspend (DynamicProviderRegistry.Profile, () -> Unit) -> FreeQuotaEvidence.Counter?) {
        if (!enabled() || stopped()) return
        val profiles = registry.list().filter { it.eligible && it.billing == DynamicProviderRegistry.Billing.FREE }
        for (profile in profiles) {
            currentCoroutineContext().ensureActive()
            if (!enabled() || stopped()) return
            val guard = {
                if (stopped()) throw CancellationException("Stopped by the owner")
                if (!enabled() || !registry.current(profile)) throw ProviderFailure.Unavailable("Provider changed")
            }
            val observed = try { guard(); read(profile, guard).also { guard() } }
                catch (cancel: CancellationException) { throw cancel }
                catch (_: Exception) { null }
            if (observed != null) registry.observe(profile) { it.quota(observed, now) }
        }
    }
}
