package org.ecangi.agent.iaaa.diag

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.util.concurrent.TimeUnit
import org.ecangi.agent.iaaa.perf.QuietWork

/** Phase 5A: the daily self-check on the app's existing WorkManager (no second scheduler; Doze-friendly; no network). */
class DiagnosticsWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    companion object {
        internal const val WORK = "eagle-daily-self-check"
        fun schedule(context: Context) = runCatching {
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.UPDATE,
                PeriodicWorkRequestBuilder<DiagnosticsWorker>(24, TimeUnit.HOURS)
                    .setConstraints(QuietWork.local()).build())
        }
    }

    override suspend fun doWork(): Result {
        Diagnostics.install(applicationContext)
        Diagnostics.check(applicationContext, daily = true)
        return Result.success()
    }
}
