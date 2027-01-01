package org.ecangi.agent.iaaa.radar

import android.content.Context
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.WorkManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import org.ecangi.agent.iaaa.provider.BoundMind
import org.ecangi.agent.iaaa.spend.SpendMeter
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Mutex
import org.ecangi.agent.iaaa.deepmemory.MemoryBackup
import org.ecangi.agent.iaaa.screen.ScreenPolicy
import java.time.Instant
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

internal class RadarRuntime private constructor(private val context: Context) {
    private val store = RadarStateStore(EncryptedRadarPersistence(context))
    private val transport = RadarTransport()
    private val enabled = AtomicBoolean(false)
    private val moduleEnabled = AtomicBoolean(false)
    private val scanLock = Mutex()
    private val scanJob = AtomicReference<Job?>()

    init { ScreenPolicy.addStopListener { halted -> if (halted) stop() } }

    fun snapshot() = store.snapshot()

    fun start() {
        val state = snapshot()
        moduleEnabled.set(true)
        enabled.set(true)
        if (!ScreenPolicy.stopped.get() && state.config?.let { it.recurring && it.approved } == true) {
            RadarWorker.schedule(context, state.generation, ExistingPeriodicWorkPolicy.KEEP)
        }
    }

    fun disableModule() = synchronized(ScreenPolicy) {
        moduleEnabled.set(false)
        stop()
    }

    fun stop() = synchronized(ScreenPolicy) {
        enabled.set(false)
        scanJob.getAndSet(null)?.cancel()
        transport.cancel()
        try {
            store.disable()
        } finally {
            WorkManager.getInstance(context).cancelUniqueWork(RadarWorker.WORK)
            RadarNotification.cancel(context)
        }
    }

    fun configure(config: RadarConfig): RadarState = synchronized(ScreenPolicy) {
        check(moduleEnabled.get() && !ScreenPolicy.stopped.get() && !MemoryBackup.restorePending(context))
        scanJob.getAndSet(null)?.cancel()
        transport.cancel()
        val written = store.configure(config)
        enabled.set(true)
        if (config.approved && config.recurring) {
            RadarWorker.schedule(context, written.generation, ExistingPeriodicWorkPolicy.CANCEL_AND_REENQUEUE)
        } else WorkManager.getInstance(context).cancelUniqueWork(RadarWorker.WORK)
        if (!config.notifications || !config.approved) RadarNotification.cancel(context)
        written
    }

    fun decide(notice: OpportunityNotice, decision: OwnerDecision): RadarState =
        synchronized(ScreenPolicy) {
            check(moduleEnabled.get() && !MemoryBackup.restorePending(context))
            store.decide(notice, decision)
        }

    fun canImport(generation: Long): Boolean = moduleEnabled.get() && !ScreenPolicy.stopped.get() &&
        !MemoryBackup.restorePending(context) && snapshot().generation == generation

    fun importLead(generation: Long, record: OpportunityRecord): RadarState? = synchronized(ScreenPolicy) {
        if (!canImport(generation)) null
        else store.importLead(generation, record)
    }

    suspend fun scan(expectedGeneration: Long?, recurring: Boolean): RadarState? {
        if (!scanLock.tryLock()) return null
        return try {
            ScreenPolicy.stoppable {
                val job = checkNotNull(currentCoroutineContext()[Job])
                scanJob.set(job)
                try { runScan(expectedGeneration, recurring) }
                finally { scanJob.compareAndSet(job, null) }
            }
        } finally {
            scanLock.unlock()
        }
    }

    private suspend fun runScan(expectedGeneration: Long?, recurring: Boolean): RadarState? {
        val state = snapshot()
        val config = state.config ?: return null
        if (!active() || !canScan(state, expectedGeneration, recurring)) return null
        val now = Instant.now()
        val radar = OpportunityRadar(OpportunitySourceRegistry(RadarSources.policies(config.approved)))
        val profile = RadarProfile.read(context)
        val sameGeneration = { active() && snapshot().generation == state.generation }
        val scan = runInterruptible(Dispatchers.IO) {
            radar.scan(RadarScanRequest(listOf(ReliefWebAdapter.ID), state.records, 1, now), sameGeneration) {
                transport.acquire(config, now, sameGeneration)
            }
        }
        currentCoroutineContext().ensureActive()
        if (!sameGeneration() || scan.state == ScanState.STOPPED) return null
        val mind = BoundMind.now(context)
        val providerId = mind.id
        val currentProfile = { sameGeneration() && RadarProfile.read(context)?.revision == profile?.revision }
        val budget = SpendMeter.Store(context).status(SpendMeter.account(providerId))
        val assessed = RadarSemanticMatcher.assess(scan.records, config, profile, providerId, recurring,
            budget.budget != null && !budget.reached && !budget.unknownMonth, now, currentProfile) {
            mind.provider(context)
        }
        currentCoroutineContext().ensureActive()
        return synchronized(ScreenPolicy) {
            if (!sameGeneration()) return@synchronized null
            // Re-read the profile after the provider returns. A changed revision cannot publish an old judgment.
            val freshProfile = RadarProfile.read(context)
            val records = if (freshProfile?.revision == profile?.revision) assessed else scan.records
            val finishing = state.copy(records = records, lastScanAt = now, scanSerial = OpportunityRecord.PENDING)
            val ranked = RadarRanker.rank(finishing, freshProfile, now, providerId)
            val relevant = scan.newAlerts.filter { alert -> ranked.any { item ->
                OpportunityDeduper.sameIdentity(item.record.notice, alert.notice) &&
                    item.disposition != RankDisposition.EXCLUDED &&
                    MatchCriterion.FUNCTION in item.match.explanations
            } }
            val saved = store.commit(state.generation, scan.copy(records = records, newAlerts = relevant),
                now, config.notifications)
            if (saved?.delivery == AlertDelivery.RESERVED) {
                store.finishDelivery(saved.generation, saved.scanSerial, RadarNotification.post(context))
            }
            saved?.let { snapshot() }
        }
    }

    private fun active(): Boolean = moduleEnabled.get() && enabled.get() && !ScreenPolicy.stopped.get() &&
        !MemoryBackup.restorePending(context)

    companion object {
        internal fun canScan(state: RadarState, generation: Long?, recurring: Boolean): Boolean =
            state.config?.let { config -> config.approved && (!recurring || config.recurring) &&
                (generation == null || generation == state.generation) } == true

        const val GENERATION = "radar_generation"
        const val TAG = "ignacio-module:radar"
        @Volatile private var instance: RadarRuntime? = null

        @Synchronized fun get(context: Context): RadarRuntime =
            instance ?: RadarRuntime(context.applicationContext).also { instance = it }
    }
}
