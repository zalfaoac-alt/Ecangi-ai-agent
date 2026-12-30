package org.ecangi.agent.iaaa.predictive

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.ecangi.agent.iaaa.MemoryProvider
import org.ecangi.agent.iaaa.ModelProviderFactory
import org.ecangi.agent.iaaa.NativeTool
import org.ecangi.agent.iaaa.ToolPermission
import org.ecangi.agent.iaaa.creative.FeedbackStore
import org.ecangi.agent.iaaa.creative.MemoryFeedbackStore
import org.ecangi.agent.iaaa.deepmemory.DeviceKey
import org.ecangi.agent.iaaa.deepmemory.EvidenceOrder
import org.ecangi.agent.iaaa.deepmemory.MemoryBackup
import org.ecangi.agent.iaaa.deepmemory.SecureJson
import org.ecangi.agent.iaaa.deepmemory.VaultInstaller
import org.ecangi.agent.iaaa.modules.AgentModule
import org.ecangi.agent.iaaa.modules.ModuleRegistry
import org.ecangi.agent.iaaa.modules.ModuleRisk
import org.ecangi.agent.iaaa.promises.CommitmentConsent
import org.ecangi.agent.iaaa.promises.CommitmentModule
import org.ecangi.agent.iaaa.promises.CommitmentStateStore
import org.ecangi.agent.iaaa.promises.PromiseStore
import org.ecangi.agent.iaaa.radar.RadarProfile
import org.ecangi.agent.iaaa.radar.RadarRuntime
import org.ecangi.agent.iaaa.radar.RadarStateStore
import org.ecangi.agent.iaaa.screen.ScreenPolicy
import org.ecangi.agent.iaaa.selfcheck.SelfCheckBoundary
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.util.concurrent.atomic.AtomicInteger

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
                                 private val evidence: PredictiveEvidence, clock: () -> Instant = Instant::now,
                                 registered: () -> ModuleRegistry?) {
    private val authority = PredictiveAuthority(store, device, registered)
    private val collector = PredictiveCollector(evidence, clock)
    /** Counts saved answers, so an alert prepared before the owner answered is not sent after it. */
    private val answers = AtomicInteger()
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
                val result = PredictiveScanPolicy.retryEvidenceOnce {
                    val answered = answers.get()
                    collector.collect(lease, active).copy(answers = answered)
                }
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
                    evidence.record { PredictiveEngine(it).respond(card, response) }.also { answers.incrementAndGet() }
            }
        }

    /**
     * Alerts only what is still true. The saved evidence is read again here, outside the fence, so that Stop never
     * waits for storage. The revision is taken before that read. Inside the fence, and with every change of a source
     * and every restore held back by [EvidenceOrder], consent, Stop, restore, his answers and the revision are
     * checked together with the dispatch: whatever began before is noticed, and whatever comes later finds the alert
     * already out.
     */
    fun notify(registry: ModuleRegistry, result: PredictiveResult) {
        val active = { current(registry, result.lease, background = true) }
        if (!active()) return
        // Responsibility is evidence too. Capture its revision before reading the current owner choice.
        val revision = evidence.revision()
        val eligible = result.batch.alertIds -
            (if (evidence.commitmentsFollowed()) result.batch.commitmentIds else emptySet())
        if (PredictiveScanPolicy.newAlerts(eligible, store.notified()).isEmpty()) {
            // A transfer during the read must not silently consume this worker opportunity.
            authority.fenced(registry) {
                if (authority.holds(registry, result.lease, true) && revision != evidence.revision())
                    throw PredictiveEvidenceChanged()
            }
            return
        }
        PredictiveScanPolicy.verifyEvidence(active) { collector.stillHolds(result, active) }
        authority.fenced(registry) {
            val allowed = device.alertsAllowed()
            val unchanged = EvidenceOrder.publish({
                result.answers == answers.get() && revision == evidence.revision()
            }) { if (allowed && authority.holds(registry, result.lease, true)) alertOnce(eligible) }
            if (!unchanged) throw PredictiveEvidenceChanged()
        }
    }

    private fun alertOnce(eligible: Set<String>) {
        val notified = store.notified()
        if (PredictiveScanPolicy.newAlerts(eligible, notified).isEmpty()) return
        // Reserve before dispatch: a crash cannot repeat a possibly delivered alert. No content persisted.
        if (!store.reserve(PredictiveScanPolicy.alertLedger(eligible, notified))) return
        // Only a definitive OFF/BLOCKED receipt permits another attempt. An exception or process loss
        // leaves the reservation intact, since Android may already have posted the notice.
        val receipt = device.postAlert()
        if (!receipt.delivered) check(store.reserve(notified)) { "Notification reservation rollback failed" }
    }

    companion object {
        @Volatile private var instance: PredictiveRuntime? = null
        @Synchronized fun get(context: Context): PredictiveRuntime =
            instance ?: create(context.applicationContext).also { instance = it }

        private fun create(context: Context) = PredictiveRuntime(
            PredictiveConsentStore(context.getSharedPreferences("predictive_authority", Context.MODE_PRIVATE),
                File(context.noBackupFilesDir, "predictive-revoked.created")),
            AndroidPredictiveDevice(context), AndroidPredictiveEvidence(context),
            registered = ModuleRegistry::activeOrNull)
    }
}

/** Phone side of the ports. The device tests exercise it with real storage, WorkManager and notifications. */
internal class AndroidPredictiveDevice(private val context: Context) : PredictiveDevice {
    override fun schedule(token: String, replace: Boolean) = PredictiveWorker.schedule(context, token, replace)
    override fun cancelWork() = PredictiveWorker.cancel(context)
    override fun cancelAlert() = PredictiveNotification.cancel(context)
    override fun alertsAllowed() = PredictiveNotification.allowed(context)
    override fun postAlert() = PredictiveNotification.post(context)
    override fun restorePending() = MemoryBackup.restorePending(context)
}

internal class AndroidPredictiveEvidence(private val context: Context) : PredictiveEvidence {
    override fun promises(now: Instant): List<Signal>? =
        MemoryBackup.stableLocalMemory(context, null as List<Signal>?) {
            DeviceKey.init(context)
            PredictiveSources.promises(PromiseStore(context.filesDir).load(), now)
        }

    override fun radar(now: Instant, zone: ZoneId): RadarRead? = RadarProfile.read(context)?.let { profile ->
        PredictiveSources.radarRead(RadarRuntime.get(context).snapshot(), profile,
            ModelProviderFactory.primaryId(context), now, zone)
    }

    override fun commitmentsFollowed() = ModuleRegistry.activeOrNull()?.isEnabled(CommitmentModule.ID) == true &&
        CommitmentStateStore(context.filesDir).load().settings.on

    override fun revision() =
        listOf(PromiseStore.revision.get(), RadarStateStore.revision.get(), EvidenceOrder.facts.get(),
            CommitmentConsent.version(null), ModuleRegistry.activeOrNull()?.generationIfEnabled(CommitmentModule.ID) ?: -1L)

    override suspend fun review(block: suspend (FeedbackStore) -> PredictionBatch): PredictionBatch? {
        check(VaultInstaller.health !in setOf(VaultInstaller.Health.DAMAGED, VaultInstaller.Health.UNAVAILABLE) &&
            !SecureJson.vaultDamaged)
        return MemoryBackup.stableLocalMemory(context, null as PredictionBatch?) { block(feedback().snapshot()) }
    }

    override fun record(block: suspend (FeedbackStore) -> Unit): Boolean =
        MemoryBackup.stableLocalMemory(context, false) { runBlocking { block(feedback()) }; true }

    private fun feedback(): MemoryFeedbackStore {
        DeviceKey.init(context)
        return MemoryFeedbackStore(MemoryProvider.getOrInit { File(context.filesDir, "sovereign_memory.json") })
    }
}
