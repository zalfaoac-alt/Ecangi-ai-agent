package org.ecangi.agent.iaaa

import org.ecangi.agent.iaaa.selfcheck.SelfCheckBoundary
import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.ecangi.agent.iaaa.modules.WorkLease
import org.ecangi.agent.iaaa.progress.WorkLog
import org.ecangi.agent.iaaa.progress.WorkOrders
import org.ecangi.agent.iaaa.progress.WorkReporter
import org.ecangi.agent.iaaa.progress.StepOrders
import org.ecangi.agent.iaaa.research.ResearchTaskReport
import org.ecangi.agent.iaaa.screen.ScreenPolicy
import org.ecangi.agent.GroqKeyStore
import org.json.JSONArray
import org.json.JSONObject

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
            if (SelfCheckBoundary.effectsBlocked(kotlin.coroutines.coroutineContext, boundAuditId)) return Outcome.SKIPPED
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
                        execute(step.instruction).also { requireDispatchAuthority() }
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
            val previous = task.steps.take(task.next).mapNotNull { it.answer }
            if (previous.isEmpty()) return instruction
            return "Previous step results (context only, NOT a citation source):\n" +
                previous.joinToString("\n") +
                "\nUse sourceIds only from read_web_page calls made during THIS step; " +
                "reread original pages before supporting a claim.\nCurrent step: " + instruction
        }

        /** A model's claim that it checked something is not itself source evidence. */
        fun selfVerificationClaim(text: String): Boolean = Regex(
            "(?iu)(تحققت(?:ُ| فعلياً| فعليا)?|تحققنا|راجعت(?:ُ| المصدر| الصفحة)?|" +
                "اطلعت على (?:المصدر|الصفحة)|قمنا بالتحقق|" +
                "\\b(?:i|we) (?:verified|checked|reviewed)\\b)"
        ).containsMatchIn(text)

        /** Accept a legacy fact {text,quote,sourceId} or a typed fact {type:"fact",text,quote,sourceId}; nothing else. */
        fun normalizedFactClaim(item: JSONObject?): JSONObject? {
            if (item == null) return null
            val typed = item.has("type")
            if (typed && item.optString("type") != "fact") return null
            val expected = if (typed) 4 else 3
            if (item.length() != expected || !item.has("text") ||
                !item.has("quote") || !item.has("sourceId")) return null
            return JSONObject().put("text", item.opt("text"))
                .put("quote", item.opt("quote")).put("sourceId", item.opt("sourceId"))
        }

        /** Each claim is independently checked; only supported literal citations survive. */
        fun verifiedFinal(raw: String, sources: Map<String, String>): BackgroundTaskStore.Verified {
            val start = raw.indexOf('[')
            val end = raw.lastIndexOf(']')
            if (start < 0 || end < start) throw VerificationFailure("verification_failed")
            val rows = try { JSONArray(raw.substring(start, end + 1)) }
                catch (_: Exception) { throw VerificationFailure("verification_failed") }
            if (rows.length() == 0) throw VerificationFailure("verification_failed")
            val checker = AnswerSourceFlow()
            val supported = mutableListOf<BackgroundTaskStore.Citation>()
            var discarded = 0
            var lastReason = "unverified_claim"
            for (i in 0 until rows.length()) {
                val claim = normalizedFactClaim(rows.optJSONObject(i))
                if (claim == null) {
                    discarded++
                    lastReason = "verification_failed"
                    continue
                }
                val text = claim.optString("text")
                if (selfVerificationClaim(text)) {
                    discarded++
                    lastReason = "unverified_claim"
                    continue
                }
                val verdict = checker.verifyClaims(JSONArray().put(claim).toString(), sources)
                val verified = verdict.lines?.singleOrNull()
                if (verified?.status == AnswerSourceFlow.Status.SUPPORTED &&
                    verified.quote != null && verified.sourceId != null) {
                    // Match the actual source substring: the saved text must equal quote byte for byte.
                    supported += BackgroundTaskStore.Citation(
                        verified.quote, verified.quote, verified.sourceId)
                } else {
                    discarded++
                    lastReason = verified?.reason ?:
                        verdict.displayText.substringAfter("(السبب: ", "verification_failed")
                            .substringBefore(')')
                    if (lastReason == "missing_quote" || lastReason == "missing_source_id")
                        lastReason = "unverified_claim"
                }
            }
            if (supported.isEmpty()) throw VerificationFailure(lastReason)
            return BackgroundTaskStore.Verified(supported, discarded)
        }

        fun failureReason(error: Exception): String = when (error) {
            is VerificationFailure -> error.code
            else -> "step_failed_${error.javaClass.simpleName}"
        }
    }

    override suspend fun doWork(): Result {
        if (SelfCheckBoundary.effectsBlocked(kotlin.coroutines.coroutineContext, inputData.getString(SelfCheckBoundary.AUDIT_ID)))
            return Result.failure(androidx.work.workDataOf("code" to SelfCheckBoundary.BLOCKED))
        org.ecangi.agent.iaaa.deepmemory.DeviceKey.init(applicationContext)   // storage fails closed in this process too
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

    private suspend fun oneStep(store: BackgroundTaskStore, taskId: String, lease: String, expectedStepId: String): Result {
        val notifier = BackgroundTaskNotifier(applicationContext)
        val log = WorkLog.of(applicationContext, taskId)
        store.get(taskId)?.steps?.forEach { log.note(WorkLog.Kind.PLANNED, it.id, it.instruction) }
        return try {
            val outcome = advanceOne(store, taskId, lease, expectedStepId) { instruction ->
                log.note(WorkLog.Kind.LOOKING, expectedStepId, instruction)
                currentCoroutineContext().ensureActive()
                val task = requireNotNull(store.get(taskId))
                executeVerifiedResearch(expectedStepId, instruction, StepOrders.changed(promptWithCheckpoints(task, instruction), log.state().orders))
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

    private suspend fun executeVerifiedResearch(stepId: String, instruction: String, prompt: String): BackgroundTaskStore.Verified {
        val readWeb = ModelProviderFactory.createReadWebTool(SourceLedger(applicationContext.filesDir))
        val search = WebSearchNativeTool.forApp(applicationContext)
        val tools = listOf<NativeTool>(search, readWeb)
        val permissions = tools.associate { it.definition.name to ToolPermission.READ_ONLY }
        val provider = ModelProviderFactory.create(applicationContext, freeFirstChat = true)
        val response = NativeToolOrchestrator(provider, tools, permissions, allowModules = false).run(prompt)
        currentCoroutineContext().ensureActive()
        // Only this step's successful read_web_page observations supply permissible citations.
        return verifiedFinal(response.text, AnswerSourceFlow().sessionSources(response.toolResults)).also { found ->
            org.ecangi.agent.iaaa.library.LibraryKeeper.fromTask(applicationContext, stepId, instruction,
                ResearchTaskReport(found.citations.joinToString("\n") { it.text }, null, true), response, null)
        }
    }
}
