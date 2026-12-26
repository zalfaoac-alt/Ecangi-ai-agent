package org.ecangi.agent.iaaa.promises

import android.content.Context
import android.net.ConnectivityManager
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import org.ecangi.agent.iaaa.modules.ModuleRegistry
import org.ecangi.agent.iaaa.selfcheck.SelfCheckBoundary
import java.util.concurrent.TimeUnit
import kotlin.coroutines.coroutineContext

/**
 * Android wakes this on its own, also after a restart of the phone. It may run late to save battery; each round
 * starts from the saved progress, so a late or cut-off round loses nothing.
 */
class CommitmentWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        val blocked = SelfCheckBoundary.effectsBlocked(coroutineContext,
            inputData.getString(SelfCheckBoundary.AUDIT_ID))
        if (blocked) return Result.failure()
        val app = applicationContext
        org.ecangi.agent.iaaa.deepmemory.DeviceKey.init(app)
        ModuleRegistry.forApp(app)   // the owner's switches and Stop, restored
        val arrived = inputData.getBoolean(ARRIVED, false)
        CommitmentRuntime.get(app).round(arrived)
        // One look waits for the network, however many rounds pass without it: days offline leave no queue behind them.
        val waiting = inputData.getBoolean(WAITED, false)
        return when {
            online(app) -> Result.success()
            waiting -> Result.retry()
            else -> Result.success().also { arrival(app, 0, RETRY, ExistingWorkPolicy.KEEP) }
        }
    }

    private fun online(context: Context): Boolean =
        context.getSystemService(ConnectivityManager::class.java)?.activeNetwork != null

    companion object {
        private const val WORK = "eagle-commitments"
        private const val NEWS = "eagle-commitments-news"
        internal const val RETRY = "eagle-commitments-online"
        private const val ARRIVED = "arrived"
        private const val WAITED = "waited_for_network"
        private const val FIRST_DELAY_MINUTES = 15L
        private const val NEWS_DELAY_MINUTES = 5L

        /** Pure: how often Android should wake the engine for the owner's two paces. */
        internal fun wakeMinutes(settings: CommitmentSettings): Long =
            minOf(settings.search.minutes, settings.alerts.minutes, CommitmentPace.HOUR.minutes)

        internal fun schedule(context: Context, settings: CommitmentSettings) {
            val request = PeriodicWorkRequestBuilder<CommitmentWorker>(wakeMinutes(settings), TimeUnit.MINUTES)
                .setInitialDelay(FIRST_DELAY_MINUTES, TimeUnit.MINUTES).addTag(CommitmentModule.TAG).build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.UPDATE, request)
        }

        /** Something may be new (a mail notification, a new message to Eagle): look soon, once for all of it. */
        internal fun news(context: Context) {
            val on = ModuleRegistry.activeOrNull()?.isEnabled(CommitmentModule.ID) == true
            if (on) arrival(context, NEWS_DELAY_MINUTES, NEWS, ExistingWorkPolicy.KEEP)
        }

        private fun arrival(context: Context, delay: Long, name: String, policy: ExistingWorkPolicy) {
            val request = OneTimeWorkRequestBuilder<CommitmentWorker>()
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setInputData(workDataOf(ARRIVED to true, WAITED to (name == RETRY))).setInitialDelay(delay, TimeUnit.MINUTES)
                .addTag(CommitmentModule.TAG).build()
            WorkManager.getInstance(context).enqueueUniqueWork(name, policy, request)
        }

        internal fun cancel(context: Context) {
            WorkManager.getInstance(context).cancelAllWorkByTag(CommitmentModule.TAG)
        }
    }
}
