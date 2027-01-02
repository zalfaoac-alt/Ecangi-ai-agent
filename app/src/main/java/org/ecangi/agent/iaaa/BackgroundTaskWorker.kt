package org.ecangi.agent.iaaa

import org.ecangi.agent.iaaa.selfcheck.SelfCheckBoundary
import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.ecangi.agent.iaaa.deepmemory.MemorySwitch
import org.ecangi.agent.iaaa.library.LibraryKeeper
import org.ecangi.agent.iaaa.library.ResearchLibrary
import org.ecangi.agent.iaaa.library.ResearchLibraryTool
import org.ecangi.agent.iaaa.modules.WorkLease
import org.ecangi.agent.iaaa.progress.WorkLog
import org.ecangi.agent.iaaa.progress.WorkOrders
import org.ecangi.agent.iaaa.progress.WorkReporter
import org.ecangi.agent.iaaa.progress.ListedTaskStep
import org.ecangi.agent.iaaa.progress.StepOrders
import org.ecangi.agent.iaaa.screen.ScreenPolicy

/** One short WorkRequest executes exactly one checkpointed step. */
class BackgroundTaskWorker(context: Context, parameters: WorkerParameters) :
    CoroutineWorker(context, parameters) {

    companion object {
        const val TASK_ID = "ignacio_task_id"
        const val EXPECTED_STEP_ID = "ignacio_expected_step_id"
        /** STOPPED: the owner's Stop is on; the step waits until he resumes it. */
        enum class Outcome { SKIPPED, STOPPED, CHECKPOINTED, FINISHED }
        const val OWNER_STOPPED = "owner_stopped"
        class VerificationFailure(val code: String) : IllegalArgumentException(code)

        suspend fun advanceOne(
            store: BackgroundTaskStore, taskId: String, workerId: String,
            expectedStepId: String? = null,
            onStart: (Int, Int) -> Unit = { _, _ -> },
            boundAuditId: String? = null,
            execute: suspend (String) -> BackgroundTaskStore.Verified
        ): Outcome {
            if (SelfCheckBoundary.effectsBlocked(kotlin.coroutines.coroutineContext,
                boundAuditId)) return Outcome.SKIPPED
            val step = store.begin(taskId, workerId, expectedStepId) ?: return Outcome.SKIPPED
            val task = requireNotNull(store.get(taskId))
            onStart(task.next + 1, task.steps.size)
            val owns = {
                store.get(taskId)?.let { current ->
                    current.state == BackgroundTaskStore.State.RUNNING && current.lease == workerId &&
                        current.steps.getOrNull(current.next)?.id == step.id
                } == true
            }
            val stops = ScreenPolicy.stops
            val result = try {
                ScreenPolicy.stoppable {
                    withContext(WorkLease.joined(owns)) {
                        requireDispatchAuthority()
                        execute(step.order).also { requireDispatchAuthority() }
                    }
                }
            } catch (e: CancellationException) {
                // A persisted task cancellation is distinct from cancellation of the enclosing coroutine.
                currentCoroutineContext().ensureActive()
                if (!owns()) return Outcome.SKIPPED
                if ((ScreenPolicy.stopped.get() || ScreenPolicy.stops != stops) &&
                    store.pause(taskId, workerId, OWNER_STOPPED)) return Outcome.STOPPED
                throw e
            }
            if (!store.complete(taskId, workerId, step.id, result)) return Outcome.SKIPPED
            return if (store.get(taskId)?.state == BackgroundTaskStore.State.COMPLETED)
                Outcome.FINISHED else Outcome.CHECKPOINTED
        }

        fun promptWithCheckpoints(task: BackgroundTaskStore.Task, instruction: String): String {
            val previous = task.steps.take(task.next).mapNotNull {
                step -> step.answer?.let { "${step.instruction}\n$it" } }
            if (previous.isEmpty()) return instruction
            return "Previous step results (context only, NOT a citation source):\n" +
                previous.joinToString("\n\n") +
                "\nCite only pages read during THIS step; " +
                "reread original pages before supporting a claim.\nCurrent step: " + instruction
        }

        fun failureReason(error: Exception): String = when (error) {
            is VerificationFailure -> error.code
            else -> "step_failed_${error.javaClass.simpleName}"
        }
    }

    override suspend fun doWork(): Result {
        if (SelfCheckBoundary.effectsBlocked(kotlin.coroutines.coroutineContext, inputData.getString(
            SelfCheckBoundary.AUDIT_ID)))
            return Result.failure(androidx.work.workDataOf("code" to SelfCheckBoundary.BLOCKED))
        // storage fails closed in this process too
        org.ecangi.agent.iaaa.deepmemory.DeviceKey.init(applicationContext)
        org.ecangi.agent.iaaa.diag.Diagnostics.install(applicationContext)
        val taskId = inputData.getString(TASK_ID) ?: return Result.failure()
        val expectedStepId = inputData.getString(EXPECTED_STEP_ID) ?: return Result.failure()
        val store = BackgroundTaskStore(applicationContext.filesDir)
        val lease = id.toString()
        if (BackgroundTaskStop.admission() == null) {   // the owner's Stop: ended for good, not kept for later
            store.cancel(taskId)
            BackgroundTaskNotifier(applicationContext).clear(taskId)
            return Result.success()
        }
        // What is told of a task starts with the task's own record: one that is over is not announced again.
        if (!WorkOrders.running(store.get(taskId))) return Result.success()
        return try {
            WorkReporter(applicationContext, taskId, title(store, taskId)).during({ setForeground(it) }) {
                if (store.get(taskId)?.research != null) org.ecangi.agent.iaaa.research.BackgroundResearchAndroidWork.run(
                    applicationContext, store, taskId, lease, expectedStepId)
                else oneStep(store, taskId, lease, expectedStepId)
            }
        } finally { WorkReporter.settle(applicationContext, taskId, store.get(taskId)) }
    }

    private suspend fun oneStep(store: BackgroundTaskStore, taskId: String, lease: String,
        expectedStepId: String): Result {
        val notifier = BackgroundTaskNotifier(applicationContext)
        val log = WorkLog.of(applicationContext, taskId)
        store.get(taskId)?.steps?.forEach { log.note(WorkLog.Kind.PLANNED, it.id, it.instruction) }
        val provider = ModelProviderFactory.create(applicationContext, freeFirstChat = true)
        return try {
            val outcome = advanceOne(store, taskId, lease, expectedStepId) { instruction ->
                log.note(WorkLog.Kind.LOOKING, expectedStepId, instruction)
                currentCoroutineContext().ensureActive()
                val task = requireNotNull(store.get(taskId))
                step(expectedStepId, instruction, StepOrders.changed(promptWithCheckpoints(task, instruction),
                    log.state().orders), provider)
            }
            if (outcome == Outcome.CHECKPOINTED) store.get(taskId)?.let { task ->
                ListedTaskStep.reviewed(provider, task)?.let { store.replan(taskId, expectedStepId, it) }
            }
            store.get(taskId)?.steps?.firstOrNull { it.id == expectedStepId && it.answer != null }?.let {
                log.note(WorkLog.Kind.FOUND, it.id, it.answer.orEmpty())
                log.note(WorkLog.Kind.CLOSED, it.id)
            }
            when (outcome) {
                Outcome.CHECKPOINTED -> BackgroundTaskController(applicationContext).let { tasks ->
                    // «Give me what you have»: the finished steps stay in the list, the others are not begun.
                    if (log.state().orders.none { it.wish == WorkLog.Wish.FINISH }) tasks.scheduleNext(taskId)
                    else if (store.cancel(taskId)) notifier.showEnd(taskId, title(store, taskId), true)
                }
                Outcome.FINISHED -> { notifier.clear(taskId); notifier.showEnd(taskId, title(store, taskId), true) }
                Outcome.SKIPPED, Outcome.STOPPED -> notifier.clear(taskId)
            }
            Result.success()
        } catch (e: CancellationException) {
            notifier.clear(taskId)
            throw e
        } catch (e: Exception) {
            store.pause(taskId, lease, failureReason(e))
            notifier.clear(taskId)
            if (store.get(taskId)?.state == BackgroundTaskStore.State.PAUSED)
                notifier.showEnd(taskId, title(store, taskId), false)
            Result.failure()
        }
    }

    private fun title(store: BackgroundTaskStore, taskId: String): String =
        store.get(taskId)?.steps?.firstOrNull()?.instruction.orEmpty()

    private suspend fun step(stepId: String, instruction: String, prompt: String,
        provider: LLMProvider): BackgroundTaskStore.Verified {
        val context = applicationContext
        val (found, answer) = ListedTaskStep.run(provider, listOf(WebSearchNativeTool.forApp(context),
            ModelProviderFactory.createReadWebTool(SourceLedger(context.filesDir)),
            ResearchLibraryTool({ ResearchLibrary.of(context) })).filter {
                MemorySwitch.permits(MemorySwitch.off(context), it.definition.name) },
            instruction, prompt)
        LibraryKeeper.fromTask(context, LibraryKeeper.Asked(stepId, instruction, null), ListedTaskStep.report(found),
            answer)
        return found
    }
}
