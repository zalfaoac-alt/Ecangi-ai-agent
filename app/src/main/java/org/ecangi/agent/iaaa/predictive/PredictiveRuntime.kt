package org.ecangi.agent.iaaa.predictive

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.ecangi.agent.iaaa.MemoryProvider
import org.ecangi.agent.iaaa.ModelProviderFactory
import org.ecangi.agent.iaaa.NativeTool
import org.ecangi.agent.iaaa.ToolPermission
import org.ecangi.agent.iaaa.creative.InsightModule
import org.ecangi.agent.iaaa.creative.MemoryFeedbackStore
import org.ecangi.agent.iaaa.deepmemory.DeviceKey
import org.ecangi.agent.iaaa.deepmemory.MemoryBackup
import org.ecangi.agent.iaaa.deepmemory.SecureJson
import org.ecangi.agent.iaaa.deepmemory.VaultInstaller
import org.ecangi.agent.iaaa.modules.AgentModule
import org.ecangi.agent.iaaa.modules.ModuleRegistry
import org.ecangi.agent.iaaa.modules.ModuleRisk
import org.ecangi.agent.iaaa.promises.PromiseStore
import org.ecangi.agent.iaaa.radar.RadarModule
import org.ecangi.agent.iaaa.radar.RadarProfile
import org.ecangi.agent.iaaa.radar.RadarRuntime
import org.ecangi.agent.iaaa.screen.ScreenPolicy
import org.ecangi.agent.iaaa.selfcheck.SelfCheckBoundary
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.util.UUID

internal class PredictiveModule(context: Context) : AgentModule {
    private val runtime = PredictiveRuntime.get(context)
    override val id = ID
    override val name = "Predictive Intelligence"
    override val description = "Local review of authorized saved commitments and relevant opportunities; optional daily generic alert."
    override val risk = ModuleRisk.MEDIUM
    override val androidPermissions = emptyList<String>()
    override val tools = emptyList<NativeTool>()
    override val toolPermissions = emptyMap<String, ToolPermission>()
    override fun start() = runtime.start()
    override fun stop() = runtime.stop()
    companion object { const val ID = "predictive" }
}

internal enum class PredictiveLimit { PROMISES_UNAVAILABLE, RADAR_UNAVAILABLE, INSIGHT_UNAVAILABLE, MEMORY_UNAVAILABLE }
internal data class PredictiveLease(val consent: PredictiveConsent,
                                    val generations: Map<String, ModuleRegistry.OperationGeneration?>) {
    fun matches(current: PredictiveConsent, generation: (String) -> ModuleRegistry.OperationGeneration?): Boolean =
        consent == current && generations.all { (id, expected) -> generation(id) == expected }
}
internal data class PredictiveResult(val lease: PredictiveLease, val asOf: Instant, val batch: PredictionBatch,
                                     val limits: Set<PredictiveLimit>) {
    val cards: List<Prediction> get() = batch.cards
}

/** Local-only runtime. Reads existing stores; only owner taps can change consent/feedback. */
internal class PredictiveRuntime private constructor(private val context: Context) {
    private val prefs = context.getSharedPreferences("predictive_authority", Context.MODE_PRIVATE)
    private val lock = Any()
    private val revokedMarker = File(context.noBackupFilesDir, "predictive-revoked.created")
    private val state = MutableStateFlow(readConsent())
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
            PredictiveWorker.schedule(context, state.value.token, replace = false)
        }
    }

    fun stop() = synchronized(lock) { moduleActive = false; revokeLocked() }

    private fun revoke() = synchronized(lock) { revokeLocked() }

    private fun revokeLocked() {
        state.value = PredictiveConsent()
        val marked = runCatching { revokedMarker.isFile || revokedMarker.createNewFile() }.getOrDefault(false)
        val saved = prefs.edit().remove(TOKEN).putBoolean(PROMISES, false).putBoolean(RADAR, false)
            .putBoolean(DAILY, false).commit()
        try { PredictiveWorker.cancel(context) } finally { PredictiveNotification.cancel(context) }
        check(marked || saved) { "Predictive consent revocation not saved" }
    }

    fun configure(registry: ModuleRegistry, promises: Boolean, radar: Boolean, daily: Boolean): Boolean =
        synchronized(registry) {
            synchronized(ScreenPolicy) {
                synchronized(lock) consentLock@{
                    if (!moduleActive || !registry.isEnabled(PredictiveModule.ID) || ScreenPolicy.stopped.get() ||
                        MemoryBackup.restorePending(context)) return@consentLock false
                    val next = PredictiveConsent(UUID.randomUUID().toString(), promises, radar, daily && (promises || radar))
                    val saved = prefs.edit().putString(TOKEN, next.token).putBoolean(PROMISES, promises)
                        .putBoolean(RADAR, radar).putBoolean(DAILY, next.daily).commit()
                    if (!saved || (revokedMarker.exists() && !revokedMarker.delete())) {
                        revokeLocked()
                        false
                    } else {
                        state.value = next
                        PredictiveNotification.cancel(context)
                        if (next.daily) PredictiveWorker.schedule(context, next.token, replace = true)
                        else PredictiveWorker.cancel(context)
                        true
                    }
                }
            }
        }

    suspend fun scan(registry: ModuleRegistry, token: String, background: Boolean): PredictiveResult? =
        withContext(Dispatchers.IO) {
            if (SelfCheckBoundary.effectsBlocked(currentCoroutineContext())) return@withContext null
            val lease = capture(registry, token, background) ?: return@withContext null
            ScreenPolicy.stoppable {
                val active = { current(registry, lease, background) }
                val result = PredictiveScanPolicy.retryEvidenceOnce { collect(lease, active) }
                currentCoroutineContext().ensureActive()
                if (!active()) throw CancellationException("Predictive consent revoked")
                result
            }
        }

    private data class SourceSnapshot(val signals: List<Signal>, val limits: Set<PredictiveLimit>)

    private suspend fun collect(lease: PredictiveLease, active: () -> Boolean): PredictiveResult {
        val now = Instant.now()
        val zone = ZoneId.of("Asia/Beirut")
        if (lease.generations[InsightModule.ID] == null) {
            return PredictiveResult(lease, now, PredictionBatch(), setOf(PredictiveLimit.INSIGHT_UNAVAILABLE))
        }
        val snapshot = sourceSnapshot(lease, now, zone, active)
        val limits = snapshot.limits.toMutableSet()
        val batch = try {
            check(VaultInstaller.health !in setOf(VaultInstaller.Health.DAMAGED, VaultInstaller.Health.UNAVAILABLE) &&
                !SecureJson.vaultDamaged)
            val projected = MemoryBackup.stableLocalMemory(context, null as PredictionBatch?) {
                PredictiveEngine(feedbackStore().snapshot()).review(snapshot.signals, now.atZone(zone).toLocalDate(), now, active)
            }
            if (projected == null) { limits += PredictiveLimit.MEMORY_UNAVAILABLE; PredictionBatch() } else projected
        } catch (cancel: CancellationException) { throw cancel }
        catch (_: Exception) { limits += PredictiveLimit.MEMORY_UNAVAILABLE; PredictionBatch() }
        // Re-read the selected saved evidence after ranking. A changed source, completion or profile
        // is not published as if it were the earlier snapshot. This does not query providers.
        PredictiveScanPolicy.verifyEvidence(active) { sourceSnapshot(lease, now, zone, active) == snapshot }
        return PredictiveResult(lease, now, batch, limits)
    }

    private fun sourceSnapshot(lease: PredictiveLease, now: Instant, zone: ZoneId, active: () -> Boolean): SourceSnapshot {
        val limits = mutableSetOf<PredictiveLimit>()
        val signals = mutableListOf<Signal>()
        if (lease.consent.promises && active()) {
            if (lease.generations["composio"] == null || !readSignals(signals) {
                    MemoryBackup.stableLocalMemory(context, null as List<Signal>?) {
                        DeviceKey.init(context)
                        PredictiveSources.promises(PromiseStore(context.filesDir).load(), now)
                    }
                }) limits += PredictiveLimit.PROMISES_UNAVAILABLE
        }
        if (lease.consent.radar && active()) {
            if (lease.generations[RadarModule.ID] == null || !readSignals(signals) {
                    val profile = RadarProfile.read(context) ?: return@readSignals null
                    val state = RadarRuntime.get(context).snapshot()
                    if (!PredictiveSources.radarAvailable(state, now)) return@readSignals null
                    PredictiveSources.radar(state, profile, ModelProviderFactory.PRIMARY_PROVIDER_ID, now, zone)
                }) limits += PredictiveLimit.RADAR_UNAVAILABLE
        }
        if (!active()) throw CancellationException("Predictive consent revoked")
        return SourceSnapshot(signals.sortedBy { it.id }, limits)
    }

    private inline fun readSignals(target: MutableList<Signal>, read: () -> List<Signal>?): Boolean = try {
        val result = read()
        if (result == null) false else { target += result; true }
    } catch (cancel: CancellationException) { throw cancel } catch (_: Exception) { false }

    private fun feedbackStore(): MemoryFeedbackStore {
        DeviceKey.init(context)
        return MemoryFeedbackStore(MemoryProvider.getOrInit {
            File(context.filesDir, "sovereign_memory.json")
        })
    }

    private fun capture(registry: ModuleRegistry, token: String, background: Boolean): PredictiveLease? =
        synchronized(registry) {
            synchronized(ScreenPolicy) {
                synchronized(lock) {
                    val config = state.value
                    if (!admitted(registry, config, token, background)) null else {
                        val ids = listOf(PredictiveModule.ID, InsightModule.ID) +
                            (if (config.promises) listOf("composio") else emptyList()) +
                            (if (config.radar) listOf(RadarModule.ID) else emptyList())
                        PredictiveLease(config, ids.associateWith(registry::operationGeneration))
                    }
                }
            }
        }

    private fun admitted(registry: ModuleRegistry, config: PredictiveConsent, token: String, background: Boolean) =
        PredictiveScanPolicy.admitted(config, token, background,
            moduleActive && ModuleRegistry.activeOrNull() === registry && registry.isEnabled(PredictiveModule.ID),
            ScreenPolicy.stopped.get() || MemoryBackup.restorePending(context))

    fun current(registry: ModuleRegistry, lease: PredictiveLease, background: Boolean = false): Boolean =
        synchronized(registry) {
            synchronized(ScreenPolicy) {
                synchronized(lock) { currentLocked(registry, lease, background) }
            }
        }

    private fun currentLocked(registry: ModuleRegistry, lease: PredictiveLease, background: Boolean) =
        lease.matches(state.value, registry::operationGeneration) &&
            admitted(registry, lease.consent, lease.consent.token, background)

    /** A stale card cannot write feedback. Recompute from current local evidence and require the same fingerprint. */
    suspend fun feedback(registry: ModuleRegistry, result: PredictiveResult, id: String, response: Feedback): Boolean =
        withContext(Dispatchers.IO) {
            if (!current(registry, result.lease) || result.cards.none { it.id == id }) return@withContext false
            val fresh = scan(registry, result.lease.consent.token, false) ?: return@withContext false
            val card = fresh.cards.singleOrNull { it.id == id } ?: return@withContext false
            currentCoroutineContext().ensureActive()
            synchronized(registry) {
                synchronized(ScreenPolicy) {
                    synchronized(lock) {
                        if (fresh.lease != result.lease || !currentLocked(registry, fresh.lease, false)) false else
                            MemoryBackup.stableLocalMemory(context, false) {
                                // The write is wholly local; holding the publication fence prevents Stop or disable crossing it.
                                runBlocking { PredictiveEngine(feedbackStore()).respond(card, response) }
                                true
                            }
                    }
                }
            }
        }

    fun notify(registry: ModuleRegistry, result: PredictiveResult) =
        synchronized(registry) {
            synchronized(ScreenPolicy) {
                synchronized(lock) {
                    if (currentLocked(registry, result.lease, true) && PredictiveNotification.allowed(context)) {
                        val notified = prefs.getStringSet(NOTIFIED, emptySet()).orEmpty()
                        val next = PredictiveScanPolicy.newAlerts(result.batch.alertIds, notified)
                        if (next.isNotEmpty()) {
                            // Reserve before dispatch: a crash cannot repeat a possibly delivered alert. No content persisted.
                            val reservation = PredictiveScanPolicy.alertLedger(
                                result.batch.alertIds, notified, complete = result.limits.isEmpty())
                            if (prefs.edit().putStringSet(NOTIFIED, reservation).commit()) PredictiveNotification.post(context)
                        }
                    }
                }
            }
        }

    private fun readConsent() = if (revokedMarker.exists()) PredictiveConsent() else PredictiveConsent(prefs.getString(TOKEN, "").orEmpty(),
        prefs.getBoolean(PROMISES, false), prefs.getBoolean(RADAR, false), prefs.getBoolean(DAILY, false))

    companion object {
        private const val TOKEN = "token"
        private const val PROMISES = "saved_promises"
        private const val RADAR = "saved_radar"
        private const val DAILY = "daily"
        private const val NOTIFIED = "notified_fingerprints"
        @Volatile private var instance: PredictiveRuntime? = null
        @Synchronized fun get(context: Context): PredictiveRuntime =
            instance ?: PredictiveRuntime(context.applicationContext).also { instance = it }
    }
}
