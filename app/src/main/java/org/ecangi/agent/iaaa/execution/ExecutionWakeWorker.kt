package org.ecangi.agent.iaaa.execution

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import androidx.work.await
import kotlinx.coroutines.CancellationException

/** A clock/network signal does not own a task lease; it wakes the immediate serial drain. */
class ExecutionWakeWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = try {
        ExecutionTasks.enqueueDrain(applicationContext).await()
        Result.success()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        Result.retry()
    }

    companion object {
        internal fun slot(earliest: Long): Long {
            val remainder = earliest % 1_000L
            return if (remainder == 0L) earliest else earliest + (1_000L - remainder)
        }

        internal fun workName(slot: Long, network: Boolean): String =
            ExecutionTasks.WAKE_TAG + if (network) "-network-$slot" else "-clock-$slot"
    }
}
