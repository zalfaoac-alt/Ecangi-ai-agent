package org.ecangi.agent.iaaa.radar

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import java.util.concurrent.TimeUnit
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import kotlinx.coroutines.CancellationException
import org.ecangi.agent.iaaa.modules.ModuleRegistry
import org.ecangi.agent.iaaa.selfcheck.SelfCheckBoundary

class RadarWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    companion object {
        internal const val WORK = "eagle-radar-recurring"
        private const val PERIOD_HOURS = 24L
        internal fun validGeneration(generation: Long) = generation >= 0

        internal fun schedule(context: Context, generation: Long, policy: ExistingPeriodicWorkPolicy) {
            val request = PeriodicWorkRequestBuilder<RadarWorker>(PERIOD_HOURS, TimeUnit.HOURS)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setInputData(workDataOf(RadarRuntime.GENERATION to generation)).addTag(RadarRuntime.TAG).build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(WORK, policy, request)
        }
    }

    override suspend fun doWork(): Result {
        val generation = inputData.getLong(RadarRuntime.GENERATION, -1L)
        val blocked = SelfCheckBoundary.effectsBlocked(kotlin.coroutines.coroutineContext,
            inputData.getString(SelfCheckBoundary.AUDIT_ID))
        return when {
            blocked || !validGeneration(generation) -> Result.failure()
            !ModuleRegistry.forApp(applicationContext).isEnabled(RadarModule.ID) -> Result.success()
            else -> scan(generation)
        }
    }

    private suspend fun scan(generation: Long): Result {
        return try {
            RadarRuntime.get(applicationContext).scan(generation, recurring = true)
            Result.success()
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            Result.failure()
        }
    }
}
