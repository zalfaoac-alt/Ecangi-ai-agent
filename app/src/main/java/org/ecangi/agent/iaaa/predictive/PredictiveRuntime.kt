package org.ecangi.agent.iaaa.predictive

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import org.ecangi.agent.iaaa.NativeTool
import org.ecangi.agent.iaaa.ToolPermission
import org.ecangi.agent.iaaa.modules.AgentModule
import org.ecangi.agent.iaaa.modules.ModuleRegistry
import org.ecangi.agent.iaaa.modules.ModuleRisk
import org.ecangi.agent.iaaa.screen.ScreenPolicy
import org.ecangi.agent.iaaa.selfcheck.SelfCheckBoundary
import java.io.File

internal class PredictiveModule(private val runtime: PredictiveRuntime) : AgentModule {
    constructor(context: Context) : this(PredictiveRuntime.get(context))
    override val id = ID
    override val name = "Predictive Intelligence"
    override val description =
        "Local review of authorized saved commitments and relevant opportunities; optional daily generic alert."
    override val risk = ModuleRisk.MEDIUM
    override val androidPermissions = emptyList<String>()
    override val tools = emptyList<NativeTool>()
    override val toolPermissions = emptyMap<String, ToolPermission>()
    override fun start() = runtime.start()
    override fun stop() = runtime.stop()
    companion object { const val ID = "predictive" }
}

/** Local-only runtime. Reads existing stores; only owner taps can change consent/feedback. */
internal class PredictiveRuntime(private val store: PredictiveConsentStore, private val device: PredictiveDevice,
                                 private val evidence: PredictiveEvidence, registered: () -> ModuleRegistry?) {
    private val authority = PredictiveAuthority(store, device, registered)
    private val collector = PredictiveCollector(evidence)
    val consent: StateFlow<PredictiveConsent> get() = authority.consent

    fun start() = authority.start()
    fun stop() = authority.stop()
    fun configure(registry: ModuleRegistry, promises: Boolean, radar: Boolean, daily: Boolean): Boolean =
        authority.configure(registry, promises, radar, daily)

    fun current(registry: ModuleRegistry, lease: PredictiveLease, background: Boolean = false): Boolean =
        authority.fenced(registry) { authority.holds(registry, lease, background) }

    suspend fun scan(registry: ModuleRegistry, token: String, background: Boolean): PredictiveResult? =
        withContext(Dispatchers.IO) {
            if (SelfCheckBoundary.effectsBlocked(currentCoroutineContext())) return@withContext null
            val lease = authority.capture(registry, token, background) ?: return@withContext null
            ScreenPolicy.stoppable {
                val active = { current(registry, lease, background) }
                val result = PredictiveScanPolicy.retryEvidenceOnce { collector.collect(lease, active) }
                currentCoroutineContext().ensureActive()
                PredictiveScanPolicy.requireActive(active)
                result
            }
        }

    /** A stale card cannot write feedback. Recompute from current local evidence and require the same fingerprint. */
    suspend fun feedback(registry: ModuleRegistry, result: PredictiveResult, id: String, response: Feedback): Boolean =
        withContext(Dispatchers.IO) {
            if (!current(registry, result.lease) || result.cards.none { it.id == id }) return@withContext false
            val fresh = scan(registry, result.lease.consent.token, false) ?: return@withContext false
            val card = fresh.cards.singleOrNull { it.id == id } ?: return@withContext false
            currentCoroutineContext().ensureActive()
            // The write is wholly local; holding the publication fence prevents Stop or disable crossing it.
            authority.fenced(registry) {
                fresh.lease == result.lease && authority.holds(registry, fresh.lease, false) &&
                    evidence.record { PredictiveEngine(it).respond(card, response) }
            }
        }

    fun notify(registry: ModuleRegistry, result: PredictiveResult) = authority.fenced(registry) {
        if (authority.holds(registry, result.lease, true) && device.alertsAllowed()) alertOnce(result)
    }

    private fun alertOnce(result: PredictiveResult) {
        val notified = store.notified()
        val eligible = result.batch.alertIds
        if (PredictiveScanPolicy.newAlerts(eligible, notified).isEmpty()) return
        // Reserve before dispatch: a crash cannot repeat a possibly delivered alert. No content persisted.
        val reservation = PredictiveScanPolicy.alertLedger(eligible, notified, complete = result.limits.isEmpty())
        if (store.reserve(reservation)) device.postAlert()
    }

    companion object {
        @Volatile private var instance: PredictiveRuntime? = null
        @Synchronized fun get(context: Context): PredictiveRuntime =
            instance ?: create(context.applicationContext).also { instance = it }

        private fun create(context: Context) = PredictiveRuntime(
            PredictiveConsentStore(context.getSharedPreferences("predictive_authority", Context.MODE_PRIVATE),
                File(context.noBackupFilesDir, "predictive-revoked.created")),
            AndroidPredictiveDevice(context), AndroidPredictiveEvidence(context), ModuleRegistry::activeOrNull)
    }
}
