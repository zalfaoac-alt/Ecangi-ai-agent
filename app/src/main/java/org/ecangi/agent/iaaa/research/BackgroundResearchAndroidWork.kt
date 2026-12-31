package org.ecangi.agent.iaaa.research

import android.content.Context
import androidx.work.ListenableWorker.Result
import kotlinx.coroutines.CancellationException
import org.ecangi.agent.iaaa.ArithmeticNativeTool
import org.ecangi.agent.iaaa.BackgroundTaskNotifier
import org.ecangi.agent.iaaa.BackgroundTaskStore
import org.ecangi.agent.iaaa.ModelProviderFactory
import org.ecangi.agent.iaaa.SourceLedger
import org.ecangi.agent.iaaa.WebSearchNativeTool
import org.ecangi.agent.iaaa.governance.StrictLocal
import org.ecangi.agent.iaaa.screen.ScreenPolicy
import java.io.File
import java.util.UUID

/** Existing WorkManager entry point, using the same typed public-web engine as foreground research. */
internal object BackgroundResearchAndroidWork {
    suspend fun run(context: Context, store: BackgroundTaskStore, taskId: String, lease: String, step: String): Result {
        val spec = store.get(taskId)?.research
        val validId = runCatching { UUID.fromString(taskId).toString() == taskId }.getOrDefault(false)
        if (spec == null || !validId) return Result.failure()
        ScreenPolicy.attach(context)
        StrictLocal.install(context)
        val notifier = BackgroundTaskNotifier(context)
        val authority = ResearchBackgroundAuthority.current(context, spec.policyToken)
        val journal = File(context.noBackupFilesDir, "background-research/$taskId.json")
        return try {
            val outcome = BackgroundResearchWork.advance(store, BackgroundResearchWork.Claim(taskId, lease, step), authority,
                onStart = { notifier.show(taskId, 1, 1) }) { task, owns ->
                val ledger = SourceLedger(context.filesDir)
                ResearchTaskExecutor(ModelProviderFactory.create(context, freeFirstChat = true),
                    listOf(WebSearchNativeTool.forApp(context), ModelProviderFactory.createReadWebTool(ledger),
                        ArithmeticNativeTool())).execute(task, journal, owns)
            }
            notifier.clear(taskId)
            when (outcome) {
                BackgroundResearchWork.Outcome.FINISHED -> {
                    notifier.showResearchEnd(taskId, store.get(taskId)?.report)
                    Result.success()
                }
                BackgroundResearchWork.Outcome.PAUSED -> {
                    notifier.showResearchEnd(taskId, null)
                    Result.failure()
                }
                BackgroundResearchWork.Outcome.SKIPPED -> Result.success()
            }
        } catch (e: CancellationException) {
            notifier.clear(taskId)
            throw e
        }
    }
}
