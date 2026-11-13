package org.ecangi.agent

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkerParameters
import androidx.work.WorkManager
import java.util.concurrent.TimeUnit

/** Connectivity-gated recovery; never replays a task whose tool phase may have started. */
class SwarmRecoveryWorker(context: Context, params: WorkerParameters) :
    CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext
        if (EngineControls(app).stopped || !EngineControls(app).internetAllowed) return Result.success()
        return try {
            SovereignMigration.ensure(app)
            val dao = SovereignDatabase.get(app).dao()
            val engine = PersistentTaskEngine(app)
            for (running in dao.runningTasks()) {
                if (AgentTaskRunner.isActive(running.id)) continue
                if (engine.requeueSafeInterrupted(running.id) == 0) {
                    // A tool call may have happened: fail closed rather than replay it.
                    engine.recoverInterrupted(running.id)
                }
            }
            var needRetry = false
            for (queued in dao.queuedTasks()) {
                if (isStopped) break
                val state = AgentTaskRunner.run(app, queued.id)
                if (state == TaskState.QUEUED) needRetry = true
            }
            if (needRetry && runAttemptCount < 5) Result.retry() else Result.success()
        } catch (e: java.io.IOException) {
            if (runAttemptCount < 5) Result.retry() else Result.failure()
        } catch (e: Exception) {
            Result.failure()
        }
    }

    companion object {
        /** Periodic fallback survives process death even when a one-time work item has finished. */
        fun ensurePeriodic(context: Context) {
            val request = PeriodicWorkRequestBuilder<SwarmRecoveryWorker>(
                15, TimeUnit.MINUTES
            ).setConstraints(Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            WorkManager.getInstance(context.applicationContext).enqueueUniquePeriodicWork(
                "ignacio_periodic_swarm_recovery", ExistingPeriodicWorkPolicy.KEEP, request)
        }
        fun schedule(context: Context) {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED).build()
            val request = OneTimeWorkRequestBuilder<SwarmRecoveryWorker>()
                .setConstraints(constraints)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                .build()
            WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
                "ignacio_safe_swarm_recovery", ExistingWorkPolicy.KEEP, request)
        }
    }
}
