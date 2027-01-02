package org.ecangi.agent.iaaa.deepmemory

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.util.concurrent.TimeUnit

/**
 * The timed copy, beside the one after each answer, on the app's existing WorkManager. It survives a restart of the
 * phone. It calls no model and acts on nothing outside the owner's chosen places, so Stop does not leave memory
 * without a backup; an interrupted run leaves the previous good copy untouched.
 */
internal class BackupWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    companion object {
        const val WORK = "eagle-memory-backup"
        private const val EVERY_HOURS = 12L
        private const val ATTEMPTS = 3

        fun schedule(context: Context) = runCatching {
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<BackupWorker>(EVERY_HOURS, TimeUnit.HOURS).build())
        }

        /** Pure: try again soon only when a place he chose failed; a missing credential needs him, not a retry. */
        fun retry(problem: BackupProblem?, failing: Boolean, attempt: Int): Boolean =
            problem == null && failing && attempt < ATTEMPTS
    }

    override suspend fun doWork(): Result {
        val written = MemoryBackup.autoBackup(applicationContext, everywhere = true)
        val ledger = BackupLedger(applicationContext)
        val failing = !written && BackupTarget.entries.any { ledger.status(it).failingSince > 0 }
        val library = org.ecangi.agent.iaaa.library.LibraryCopies
        runCatching { org.ecangi.agent.iaaa.library.LibraryOwed.of(applicationContext).retry(
            org.ecangi.agent.iaaa.library.ResearchLibrary.of(applicationContext)) }
        val libraryFailing = !library.run(applicationContext) &&
            library.again(library.state(applicationContext).trouble)
        runCatching { org.ecangi.agent.iaaa.library.LibraryRoom.askIfShort(applicationContext) }
        BackupAlert.postIfDue(applicationContext, ledger)
        return if (retry(ledger.problem, failing, runAttemptCount) ||
            retry(null, libraryFailing, runAttemptCount)) Result.retry() else Result.success()
    }
}
