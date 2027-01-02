package org.ecangi.agent.iaaa.meaning

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import org.ecangi.agent.iaaa.MemoryProvider
import org.ecangi.agent.iaaa.deepmemory.MemorySearch
import org.ecangi.agent.iaaa.library.ResearchLibrary

/**
 * Brings the model once, then learns by itself, each night and after it arrives, the meaning of all that is
 * remembered.
 */
class MeaningWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext
        if (!MeaningMemory.isOn(app)) return Result.success()
        val files = MeaningMemory.files(app)
        try { if (!files.ready) files.fetch() } catch (_: IOException) { return Result.retry() }
        // Switched off while it was still coming: it does not stay.
        if (!MeaningMemory.isOn(app)) { files.remove(); return Result.success() }
        MeaningMemory.install(app)
        val memory = MeaningMemory.current ?: return Result.retry()
        sweep(app)
        memory.learn { !isStopped }
        memory.rest()
        return if (isStopped) Result.retry() else Result.success()
    }

    /** Every text that may be looked for is shown to the index once: it learns the new and drops what is gone. */
    private suspend fun sweep(app: Context) {
        val index = MeaningMemory.current?.index ?: return
        val (texts, whole) = runCatching {
            MemorySearch.texts(app, MemoryProvider.getOrInit { File(app.filesDir, "sovereign_memory.json") })
        }.getOrElse { if (it is CancellationException) throw it else return }
        index.sweep()
        index.want(texts + ResearchLibrary.texts(ResearchLibrary.of(app).all()))
        // Nothing is dropped on the strength of a memory that could not be read whole.
        if (whole) index.swept()
    }

    companion object {
        private const val NAME = "eagle-meaning"
        private const val NIGHTLY = "eagle-meaning-nightly"
        private const val WAIT = 10L

        fun plan(context: Context, now: Boolean = false) {
            val work = WorkManager.getInstance(context)
            val net = Constraints.Builder().setRequiredNetworkType(
                network(MeaningMemory.files(context).ready, MeaningMemory.anyNetwork(context))).build()
            if (now || !MeaningMemory.files(context).ready) work.enqueueUniqueWork(
                NAME, if (now) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP,
                OneTimeWorkRequestBuilder<MeaningWorker>().setConstraints(net).setBackoffCriteria(
                    androidx.work.BackoffPolicy.EXPONENTIAL, WAIT, TimeUnit.MINUTES).build())
            work.enqueueUniquePeriodicWork(NIGHTLY, ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<MeaningWorker>(1, TimeUnit.DAYS)
                .setConstraints(Constraints.Builder().setRequiresCharging(true).build()).setInitialDelay(
                    1, TimeUnit.DAYS).build())
        }

        /**
         * Pure: what is here needs no network; what must be brought waits for one that costs him nothing, unless he
         * said otherwise.
         */
        internal fun network(here: Boolean, anyAllowed: Boolean): NetworkType = when {
            here -> NetworkType.NOT_REQUIRED
            anyAllowed -> NetworkType.CONNECTED
            else -> NetworkType.UNMETERED
        }

        fun cancel(context: Context) { WorkManager.getInstance(context).let { it.cancelUniqueWork(NAME)
            it.cancelUniqueWork(NIGHTLY) } }
    }
}
