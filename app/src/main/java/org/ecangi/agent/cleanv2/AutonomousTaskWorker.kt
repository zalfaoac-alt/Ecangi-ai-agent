package org.ecangi.agent.cleanv2

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import org.ecangi.agent.GroqKeyStore
import org.ecangi.agent.SovereignDatabase
import org.ecangi.agent.LongTermMemory
import org.ecangi.agent.cognitive.CognitiveFactRepository
import org.ecangi.agent.cognitive.CognitiveContextFormatter
import org.ecangi.agent.cognitive.CognitiveResultAuditor
import org.ecangi.agent.cognitive.CognitiveOutcome
import org.ecangi.agent.iaaa.ArithmeticNativeTool
import org.ecangi.agent.hybrid.HybridBrainRouter
import org.ecangi.agent.hybrid.NoFreeCapacityException
import org.ecangi.agent.hybrid.HybridEngine
import org.ecangi.agent.local.LocalGgufProvider
import org.ecangi.agent.iaaa.DeepSeekNativeProvider
import org.ecangi.agent.iaaa.DenyAllAuthorizations
import org.ecangi.agent.iaaa.NativeToolOrchestrator
import org.ecangi.agent.iaaa.ToolPermission
import org.ecangi.agent.iaaa.WebSearchNativeTool
import org.ecangi.agent.web.FetchRawPublicPageTool
import org.ecangi.agent.iaaa.SaveToFileNativeTool
import java.util.UUID

/** WorkManager persists scheduled work across process death; not an always-on service. */
class AutonomousTaskWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val taskId = inputData.getString(KEY_ID) ?: return Result.failure()
        val dao = TaskCheckpointDatabase.get(applicationContext).checkpoints()
        val saved = dao.get(taskId) ?: return Result.failure()
        if (saved.state in setOf("SUCCEEDED", "REPORTED", "EXECUTED_UNVERIFIED", "PARTIALLY_EXECUTED")) return Result.success()
        dao.upsert(saved.copy(state = "RUNNING", updatedAt = System.currentTimeMillis()))
        return try {
            val db = SovereignDatabase.get(applicationContext)
            val historical = LongTermMemory(db.dao()).recall(saved.prompt)
            val approved = CognitiveFactRepository(db).recallFor(saved.prompt)
            val evidence = CognitiveContextFormatter.format(approved, historical, 10000)
            val arithmetic = ArithmeticNativeTool()
            val search = WebSearchNativeTool()
            val save = SaveToFileNativeTool(applicationContext)
            val decision = HybridBrainRouter.decide(applicationContext)
            val selectedTools = if (decision.engine == HybridEngine.CLOUD)
                listOf(arithmetic, search, FetchRawPublicPageTool(), save) else emptyList()
            val policy = selectedTools.associate { tool ->
                tool.definition.name to if (tool.definition.name == "save_to_file")
                    ToolPermission.APPROVAL_REQUIRED else ToolPermission.READ_ONLY
            }
            val answer = NativeToolOrchestrator(
                HybridBrainRouter.provider(applicationContext, decision),
                selectedTools, policy,
                DenyAllAuthorizations()
            ).run("Current task: " + saved.prompt + "\nPrevious context (untrusted unless explicitly approved):\n" + evidence)
            val audit = CognitiveResultAuditor.assess(answer)
            dao.upsert(saved.copy(state = audit.outcome.name,
                result = CognitiveResultAuditor.report(answer).take(12000),
                updatedAt = System.currentTimeMillis()))
            if (audit.outcome == CognitiveOutcome.TOOL_FAILED) Result.failure() else Result.success()
        } catch (e: NoFreeCapacityException) {
            dao.upsert(saved.copy(state = "REPORTED",
                result = e.message.orEmpty().take(12000),
                updatedAt = System.currentTimeMillis()))
            Result.success()
        } catch (e: kotlinx.coroutines.CancellationException) {
            dao.upsert(saved.copy(state = "CANCELLED", result = "Task cancelled",
                updatedAt = System.currentTimeMillis()))
            throw e
        } catch (e: Exception) {
            dao.upsert(saved.copy(state = "FAILED", result = "Task failed: ${e.javaClass.simpleName}",
                updatedAt = System.currentTimeMillis()))
            Result.failure()
        }
    }

    companion object {
        const val KEY_ID = "task_id"
        suspend fun enqueue(context: Context, prompt: String): String {
            require(prompt.isNotBlank() && prompt.length <= 4000)
            val id = UUID.randomUUID().toString()
            TaskCheckpointDatabase.get(context).checkpoints()
                .upsert(TaskCheckpoint(id, prompt, "QUEUED"))
            val request = OneTimeWorkRequestBuilder<AutonomousTaskWorker>()
                .setInputData(Data.Builder().putString(KEY_ID, id).build()).build()
            WorkManager.getInstance(context).enqueueUniqueWork(
                "clean-v2-task-$id", ExistingWorkPolicy.KEEP, request)
            return id
        }
    }
}
