package org.ecangi.agent.iaaa.diag

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.util.concurrent.TimeUnit

/** Phase 5A: the daily self-check on the app's existing WorkManager (no second scheduler; Doze-friendly; no network). */
class DiagnosticsWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    companion object {
        internal const val WORK = "eagle-daily-self-check"
        fun schedule(context: Context) = runCatching {
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<DiagnosticsWorker>(24, TimeUnit.HOURS).build())
            if (ComprehensiveAudit.lastReport(context) == null) {
                WorkManager.getInstance(context).enqueueUniqueWork("eagle-audit-current-build",
                    androidx.work.ExistingWorkPolicy.KEEP,
                    androidx.work.OneTimeWorkRequestBuilder<DiagnosticsWorker>().build())
            }
        }
    }

    override suspend fun doWork(): Result {
        Diagnostics.install(applicationContext)
        return try {
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                ComprehensiveAudit.run(applicationContext)
            }
            Result.success()
        } catch (e: java.util.concurrent.CancellationException) { throw e }
        catch (e: Exception) { Result.failure() }
    }
}
