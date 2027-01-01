package org.ecangi.agent.iaaa.schedule

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.util.concurrent.TimeUnit
import org.ecangi.agent.iaaa.selfcheck.SelfCheckBoundary

/**
 * An alarm that could not be set again (the store closed, the clock refusing) is set again a little later, without
 * waiting for him to open Eagle or restart the phone. It only plans; it never runs a task and never calls a model.
 */
class ReplanWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    companion object {
        private const val NAME = "eagle-schedule-replan"
        private const val FIRST_MINUTES = 5L
        private const val MOST_TRIES = 8

        internal enum class Next { DONE, AGAIN, GIVE_UP }

        /** Pure: [left] = how many entries still have no alarm; null = the schedule could not even be read. */
        internal fun next(left: Int?, tried: Int): Next = when {
            left == 0 -> Next.DONE
            tried + 1 < MOST_TRIES -> Next.AGAIN
            else -> Next.GIVE_UP
        }

        fun later(context: Context) {
            runCatching {
                WorkManager.getInstance(context).enqueueUniqueWork(NAME, ExistingWorkPolicy.KEEP,
                    OneTimeWorkRequestBuilder<ReplanWorker>().setInitialDelay(FIRST_MINUTES, TimeUnit.MINUTES)
                        .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, FIRST_MINUTES, TimeUnit.MINUTES).build())
            }.onFailure { ScheduledWorker.trace("-", "replan_enqueue_failed", it.javaClass.simpleName) }
        }
    }

    override suspend fun doWork(): Result {
        if (SelfCheckBoundary.effectsBlocked(kotlin.coroutines.coroutineContext,
                inputData.getString(SelfCheckBoundary.AUDIT_ID))) return Result.failure()
        return when (next(ScheduledWorker.replan(applicationContext).getOrNull(), runAttemptCount)) {
            Next.DONE -> Result.success()
            Next.AGAIN -> Result.retry()
            Next.GIVE_UP -> Result.failure()
        }
    }
}
