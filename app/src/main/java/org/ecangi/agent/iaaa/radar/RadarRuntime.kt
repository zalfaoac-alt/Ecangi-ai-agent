package org.ecangi.agent.iaaa.radar

import android.content.Context
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.WorkManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Mutex
import org.ecangi.agent.iaaa.deepmemory.MemoryBackup
import org.ecangi.agent.iaaa.screen.ScreenPolicy
import java.time.Instant
import java.util.concurrent.atomic.AtomicBoolean

internal class RadarRuntime private constructor(private val context: Context) {
    private val store = RadarStateStore(EncryptedRadarPersistence(context))
    private val transport = RadarTransport()
    private val enabled = AtomicBoolean(false)
    private val moduleEnabled = AtomicBoolean(false)
    private val scanLock = Mutex()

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
                val state = snapshot()
                val config = state.config ?: return@stoppable null
                if (!active() || !canScan(state, expectedGeneration, recurring)) return@stoppable null
                val now = Instant.now()
                val radar = OpportunityRadar(OpportunitySourceRegistry(RadarSources.policies(config.approved)))
                val profile = RadarProfile.read(context)
                val scan = runInterruptible(Dispatchers.IO) {
                    radar.scan(RadarScanRequest(listOf(ReliefWebAdapter.ID), state.records, 1, now),
                        { active() && snapshot().generation == state.generation }) {
                        transport.acquire(config, now) { active() && snapshot().generation == state.generation }
                    }
                }
                currentCoroutineContext().ensureActive()
                synchronized(ScreenPolicy) {
                    if (!active()) return@synchronized null
                    val ranked = RadarRanker.rank(state.copy(records = scan.records, lastScanAt = now), profile, now)
                    val relevant = scan.newAlerts.filter { alert -> ranked.any { item ->
                        OpportunityDeduper.sameIdentity(item.record.notice, alert.notice) &&
                            item.disposition != RankDisposition.EXCLUDED &&
                            MatchCriterion.FUNCTION in item.match.explanations
                    } }
                    val saved = store.commit(state.generation, scan.copy(newAlerts = relevant), now, config.notifications)
                    if (saved?.delivery == AlertDelivery.RESERVED) {
                        store.finishDelivery(saved.generation, saved.scanSerial, RadarNotification.post(context))
                    }
                    saved?.let { snapshot() }
                }
            }
        } finally {
            scanLock.unlock()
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
