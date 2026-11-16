package org.ecangi.agent.cleanv2

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import org.ecangi.agent.GroqKeyStore
import org.ecangi.agent.iaaa.ArithmeticNativeTool
import org.ecangi.agent.iaaa.DeepSeekNativeProvider
import org.ecangi.agent.iaaa.DenyAllAuthorizations
import org.ecangi.agent.iaaa.NativeToolOrchestrator
import org.ecangi.agent.iaaa.ToolPermission
import org.ecangi.agent.iaaa.WebSearchNativeTool
import org.ecangi.agent.iaaa.SaveToFileNativeTool
import java.util.UUID

/** WorkManager persists scheduled work across process death; not an always-on service. */
class AutonomousTaskWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val taskId = inputData.getString(KEY_ID) ?: return Result.failure()
        val dao = TaskCheckpointDatabase.get(applicationContext).checkpoints()
        val saved = dao.get(taskId) ?: return Result.failure()
        if (saved.state == "SUCCEEDED") return Result.success()
        dao.upsert(saved.copy(state = "RUNNING", updatedAt = System.currentTimeMillis()))
        return try {
            val arithmetic = ArithmeticNativeTool()
            val search = WebSearchNativeTool()
            val save = SaveToFileNativeTool(applicationContext)
            val answer = NativeToolOrchestrator(
                DeepSeekNativeProvider({ GroqKeyStore(applicationContext, "deepseek").read() }),
                listOf(arithmetic, search, save),
                mapOf(arithmetic.definition.name to ToolPermission.READ_ONLY,
                    search.definition.name to ToolPermission.READ_ONLY,
                    save.definition.name to ToolPermission.APPROVAL_REQUIRED),
                DenyAllAuthorizations()
            ).run(saved.prompt)
            dao.upsert(saved.copy(state = "SUCCEEDED", result = answer.text,
                updatedAt = System.currentTimeMillis()))
            Result.success()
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
