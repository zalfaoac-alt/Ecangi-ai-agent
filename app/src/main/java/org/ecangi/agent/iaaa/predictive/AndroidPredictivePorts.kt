package org.ecangi.agent.iaaa.predictive

import android.content.Context
import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.MemoryProvider
import org.ecangi.agent.iaaa.ModelProviderFactory
import org.ecangi.agent.iaaa.creative.FeedbackStore
import org.ecangi.agent.iaaa.creative.MemoryFeedbackStore
import org.ecangi.agent.iaaa.deepmemory.DeviceKey
import org.ecangi.agent.iaaa.deepmemory.MemoryBackup
import org.ecangi.agent.iaaa.deepmemory.SecureJson
import org.ecangi.agent.iaaa.deepmemory.VaultInstaller
import org.ecangi.agent.iaaa.promises.PromiseStore
import org.ecangi.agent.iaaa.radar.RadarProfile
import org.ecangi.agent.iaaa.radar.RadarRuntime
import java.io.File
import java.time.Instant
import java.time.ZoneId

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

    override fun radar(now: Instant, zone: ZoneId): List<Signal>? = RadarProfile.read(context)?.let { profile ->
        val state = RadarRuntime.get(context).snapshot()
        if (!PredictiveSources.radarAvailable(state, now)) null
        else PredictiveSources.radar(state, profile, ModelProviderFactory.PRIMARY_PROVIDER_ID, now, zone)
    }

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
