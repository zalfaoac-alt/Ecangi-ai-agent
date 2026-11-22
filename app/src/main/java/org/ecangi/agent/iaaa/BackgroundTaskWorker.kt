package org.ecangi.agent.iaaa

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.ecangi.agent.GroqKeyStore

/** One WorkRequest executes at most one planned step, then commits a checkpoint. */
class BackgroundTaskWorker(context: Context, parameters: WorkerParameters) :
    CoroutineWorker(context, parameters) {

    companion object {
        const val TASK_ID = "ignacio_task_id"

        enum class Outcome { SKIPPED, CHECKPOINTED, FINISHED }

        /** Testable checkpoint boundary: no subsequent step is executed by this invocation. */
        suspend fun advanceOne(
            store: BackgroundTaskStore,
            taskId: String,
            workerId: String,
            execute: suspend (String) -> String
        ): Outcome {
            val step = store.begin(taskId, workerId) ?: return Outcome.SKIPPED
            val answer = execute(step.instruction)
            if (!store.complete(taskId, workerId, step.id, answer)) return Outcome.SKIPPED
            return if (store.get(taskId)?.state == BackgroundTaskStore.State.COMPLETED)
                Outcome.FINISHED else Outcome.CHECKPOINTED
        }

        /** Compose from durable verified answers, never from cached raw page text. */
        fun promptWithCheckpoints(task: BackgroundTaskStore.Task, instruction: String): String {
            val previous = task.steps.take(task.next).mapNotNull { it.answer }
            if (previous.isEmpty()) return instruction
            return "Previously verified step answers (context only, not fresh citations):\n" +
                previous.joinToString("\n") +
                "\nReread original sources before citing any new claim.\nCurrent step: " + instruction
        }

        /** A self-reported check is not proof of a source read. */
        fun selfVerificationClaim(text: String): Boolean = Regex(
            "(?iu)(تحققت(?:ُ| فعلياً| فعليا)?|تحققنا|راجعت(?:ُ| المصدر| الصفحة)?|" +
                "اطلعت على (?:المصدر|الصفحة)|قمنا بالتحقق|" +
                "\\b(?:i|we) (?:verified|checked|reviewed)\\b)"
        ).containsMatchIn(text)

        /** Reject unverifiable statements rather than store them as final answers. */
        fun verifiedFinal(raw: String, sources: Map<String, String>): String {
            val checked = AnswerSourceFlow().verifyClaims(raw, sources)
            require(checked.lines != null) { "verification_failed" }
            val supported = checked.lines.filter {
                it.status == AnswerSourceFlow.Status.SUPPORTED && !selfVerificationClaim(it.text)
            }
            require(supported.isNotEmpty() && supported.size == checked.lines.size) {
                "unverified_claim"
            }
            return supported.joinToString("\n") { it.text }
        }
    }

    override suspend fun doWork(): Result {
        val taskId = inputData.getString(TASK_ID) ?: return Result.failure()
        val store = BackgroundTaskStore(applicationContext.filesDir)
        val lease = id.toString()
        return try {
            val outcome = advanceOne(store, taskId, lease) { prompt ->
                currentCoroutineContext().ensureActive()
                val task = requireNotNull(store.get(taskId))
                executeVerifiedResearch(promptWithCheckpoints(task, prompt))
            }
            if (outcome == Outcome.CHECKPOINTED) {
                BackgroundTaskController(applicationContext).scheduleNext(taskId)
            }
            Result.success()
        } catch (e: CancellationException) {
            // User cancellation is persisted by the controller before WorkManager cancel.
            // OS-initiated interruption leaves the in-progress step available for retry.
            throw e
        } catch (e: Exception) {
            val reason = when (e) {
                is IllegalArgumentException -> "verification_failed"
                else -> "step_failed_${e.javaClass.simpleName}"
            }
            store.pause(taskId, lease, reason)
            Result.failure()
        }
    }

    private suspend fun executeVerifiedResearch(prompt: String): String {
        val readWeb = ReadWebPageNativeTool(SourceLedger(applicationContext.filesDir))
        val search = WebSearchNativeTool()
        val tools = listOf<NativeTool>(search, readWeb)
        val permissions = tools.associate { it.definition.name to ToolPermission.READ_ONLY }
        val provider = DeepSeekNativeProvider({
            GroqKeyStore(applicationContext, "deepseek").read()
        })
        val response = NativeToolOrchestrator(provider, tools, permissions).run(prompt)
        currentCoroutineContext().ensureActive()
        return verifiedFinal(response.text, AnswerSourceFlow().sessionSources(response.toolResults))
    }
}
