package org.ecangi.agent

import android.content.Context
import org.ecangi.agent.iaaa.StorageRecovery
import org.ecangi.agent.iaaa.deepmemory.BackupWorker
import org.ecangi.agent.iaaa.documents.DocumentFiles
import org.ecangi.agent.iaaa.provider.DynamicProviderQuotaWorker
import java.io.File

/**
 * What every process of Eagle needs soon but no first picture waits for: done beside the start, one after the other.
 */
internal object AfterStart {
    private const val AN_HOUR_MS = 3_600_000L

    fun run(context: Context) {
        val app = context.applicationContext
        Thread({ steps(app).forEach { step -> runCatching(step) } }, "eagle-after-start").start()
    }

    /** One step that fails does not stop the next. */
    fun steps(app: Context): List<() -> Unit> = listOf(
        { BackupWorker.schedule(app) },
        { DynamicProviderQuotaWorker.schedule(app) },
        { org.ecangi.agent.iaaa.meaning.MeaningMemory.install(app) },
        { StorageRecovery.sweepUnfinished(folders(app.filesDir), System.currentTimeMillis() - AN_HOUR_MS) }
    )

    /** Where his files appear, and where a crash may have left the hidden start of one. */
    fun folders(filesDir: File): List<File> =
        listOf(File(filesDir, "documents"), DocumentFiles.directory(filesDir), File(filesDir, "agent_outputs"))
}
