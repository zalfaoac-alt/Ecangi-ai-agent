package org.ecangi.agent.iaaa.predictive

import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.ecangi.agent.iaaa.creative.InsightModule
import org.ecangi.agent.iaaa.modules.ModuleRegistry
import org.ecangi.agent.iaaa.notice.NoticeResult
import org.ecangi.agent.iaaa.radar.RadarModule
import org.ecangi.agent.iaaa.screen.ScreenPolicy
import java.io.File
import java.util.UUID

internal const val PROMISES_SOURCE = "composio"

/** Phone effects of consent. No evidence, title or identity crosses this boundary. */
internal interface PredictiveDevice {
    fun schedule(token: String, replace: Boolean)
    fun cancelWork()
    fun cancelAlert()
    fun alertsAllowed(): Boolean
    fun postAlert(): NoticeResult
    fun restorePending(): Boolean
}

internal data class PredictiveLease(val consent: PredictiveConsent,
                                    val generations: Map<String, ModuleRegistry.OperationGeneration?>) {
    fun matches(current: PredictiveConsent, generation: (String) -> ModuleRegistry.OperationGeneration?): Boolean =
        consent == current && generations.all { (id, expected) -> generation(id) == expected }
}

/** Device-local consent. The marker file keeps a revocation durable even when the preferences cannot be written. */
internal class PredictiveConsentStore(private val prefs: SharedPreferences, private val revokedMarker: File) {
    fun read(): PredictiveConsent = if (revokedMarker.exists()) PredictiveConsent() else PredictiveConsent(
        prefs.getString(TOKEN, "").orEmpty(), prefs.getBoolean(PROMISES, false),
        prefs.getBoolean(RADAR, false), prefs.getBoolean(DAILY, false))

    fun save(next: PredictiveConsent): Boolean {
        val saved = prefs.edit().putString(TOKEN, next.token).putBoolean(PROMISES, next.promises)
            .putBoolean(RADAR, next.radar).putBoolean(DAILY, next.daily).commit()
        return saved && (!revokedMarker.exists() || revokedMarker.delete())
    }

    /** True when at least one durable record of the revocation was written. */
    fun revoke(): Boolean {
        val marked = runCatching { revokedMarker.isFile || revokedMarker.createNewFile() }.getOrDefault(false)
        val saved = prefs.edit().remove(TOKEN).putBoolean(PROMISES, false).putBoolean(RADAR, false)
            .putBoolean(DAILY, false).commit()
        return marked || saved
    }

    fun notified(): Set<String> = prefs.getStringSet(NOTIFIED, emptySet()).orEmpty()
    fun reserve(ids: Set<String>): Boolean = prefs.edit().putStringSet(NOTIFIED, ids).commit()

    private companion object {
        const val TOKEN = "token"
        const val PROMISES = "saved_promises"
        const val RADAR = "saved_radar"
        const val DAILY = "daily"
        const val NOTIFIED = "notified_fingerprints"
    }
}

/** The owner's consent and every fence that can end it: Stop, module off, restore, a newer consent. */
internal class PredictiveAuthority(private val store: PredictiveConsentStore, private val device: PredictiveDevice,
                                   private val registered: () -> ModuleRegistry?) {
    private val lock = Any()
    private val state = MutableStateFlow(store.read())
    val consent: StateFlow<PredictiveConsent> get() = state
    private var moduleActive = false

    init {
        ScreenPolicy.addStopListener { stopped -> if (stopped) revoke() }
        // A worker can be the first process entry after a durable owner Stop.
        if (ScreenPolicy.stopped.get()) runCatching { revoke() }
    }

    fun start() = synchronized(lock) {
        moduleActive = true
        if (!ScreenPolicy.stopped.get() && state.value.daily && state.value.token.isNotBlank()) {
            device.schedule(state.value.token, replace = false)
        }
    }

    fun stop() = synchronized(lock) { moduleActive = false; revoke() }

    private fun revoke() = synchronized(lock) {
        state.value = PredictiveConsent()
        val durable = store.revoke()
        try { device.cancelWork() } finally { device.cancelAlert() }
        check(durable) { "Predictive consent revocation not saved" }
    }

    /** The one lock order of this phase: registry, Stop, consent. */
    fun <T> fenced(registry: ModuleRegistry, block: () -> T): T =
        synchronized(registry) { synchronized(ScreenPolicy) { synchronized(lock) { block() } } }

    fun configure(registry: ModuleRegistry, promises: Boolean, radar: Boolean, daily: Boolean): Boolean =
        fenced(registry) {
            if (moduleActive && registry.isEnabled(PredictiveModule.ID) && !blocked()) {
                grant(PredictiveConsent(UUID.randomUUID().toString(), promises, radar, daily && (promises || radar)))
            } else false
        }

    private fun grant(next: PredictiveConsent): Boolean {
        val saved = store.save(next)
        if (saved) {
            state.value = next
            device.cancelAlert()
            if (next.daily) device.schedule(next.token, replace = true) else device.cancelWork()
        } else revoke()
        return saved
    }

    fun capture(registry: ModuleRegistry, token: String, background: Boolean): PredictiveLease? = fenced(registry) {
        val config = state.value
        if (!admitted(registry, config, token, background)) null else {
            val ids = listOf(PredictiveModule.ID, InsightModule.ID) +
                (if (config.promises) listOf(PROMISES_SOURCE) else emptyList()) +
                (if (config.radar) listOf(RadarModule.ID) else emptyList())
            PredictiveLease(config, ids.associateWith(registry::operationGeneration))
        }
    }

    /** Call inside [fenced] when an effect depends on the answer. */
    fun holds(registry: ModuleRegistry, lease: PredictiveLease, background: Boolean): Boolean =
        lease.matches(state.value, registry::operationGeneration) &&
            admitted(registry, lease.consent, lease.consent.token, background)

    private fun admitted(registry: ModuleRegistry, config: PredictiveConsent, token: String, background: Boolean) =
        PredictiveScanPolicy.admitted(config, token, background,
            moduleActive && registered() === registry && registry.isEnabled(PredictiveModule.ID), blocked())

    private fun blocked() = ScreenPolicy.stopped.get() || device.restorePending()
}
