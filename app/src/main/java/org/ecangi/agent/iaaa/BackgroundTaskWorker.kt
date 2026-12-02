package org.ecangi.agent.iaaa

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.ecangi.agent.GroqKeyStore
import org.ecangi.agent.iaaa.screen.ScreenPolicy
import java.util.concurrent.atomic.AtomicBoolean
import org.json.JSONArray
import org.json.JSONObject

/** One short WorkRequest executes exactly one checkpointed step. */
class BackgroundTaskWorker(context: Context, parameters: WorkerParameters) :
    CoroutineWorker(context, parameters) {

    companion object {
        const val TASK_ID = "ignacio_task_id"
        const val EXPECTED_STEP_ID = "ignacio_expected_step_id"
        enum class Outcome { SKIPPED, CHECKPOINTED, FINISHED, OWNER_STOPPED }
        class VerificationFailure(val code: String) : IllegalArgumentException(code)

        suspend fun advanceOne(
            store: BackgroundTaskStore, taskId: String, workerId: String,
            expectedStepId: String? = null,
            onStart: (Int, Int) -> Unit = { _, _ -> },
            isOwnerStopped: () -> Boolean = { false },
            execute: suspend (String) -> BackgroundTaskStore.Verified
        ): Outcome {
            fun stopped(): Outcome =
                if (store.pauseForOwnerStop(taskId, workerId, expectedStepId)) Outcome.OWNER_STOPPED else Outcome.SKIPPED
            if (isOwnerStopped()) return stopped()
            val step = store.begin(taskId, workerId, expectedStepId) ?: return Outcome.SKIPPED
            val task = store.get(taskId) ?: return Outcome.SKIPPED
            onStart(task.next + 1, task.steps.size)
            if (isOwnerStopped()) return stopped()
            val result = execute(step.instruction)
            currentCoroutineContext().ensureActive()
            if (!store.complete(taskId, workerId, step.id, result) { !isOwnerStopped() })
                return if (isOwnerStopped()) stopped() else Outcome.SKIPPED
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
        org.ecangi.agent.iaaa.deepmemory.DeviceKey.init(applicationContext)   // storage fails closed in this process too
        org.ecangi.agent.iaaa.diag.Diagnostics.install(applicationContext)
        val taskId = inputData.getString(TASK_ID) ?: return Result.failure()
        val expectedStepId = inputData.getString(EXPECTED_STEP_ID) ?: return Result.failure()
        val store = BackgroundTaskStore(applicationContext.filesDir)
        val notifier = BackgroundTaskNotifier(applicationContext)
        val lease = id.toString()
        ScreenPolicy.attach(applicationContext)
        val ownerStopped = AtomicBoolean(false)
        val recordStop: (Boolean) -> Unit = { stopped -> if (stopped) ownerStopped.set(true) }
        fun stopRequested() = ownerStopped.get() || ScreenPolicy.stopped.get()
        ScreenPolicy.addStopListener(recordStop)
        return try {
            val outcome = ScreenPolicy.stoppable {
                advanceOne(store, taskId, lease, expectedStepId,
                    onStart = { step, total -> notifier.show(taskId, step, total) },
                    isOwnerStopped = ::stopRequested) { instruction ->
                    currentCoroutineContext().ensureActive()
                    val task = requireNotNull(store.get(taskId))
                    executeVerifiedResearch(promptWithCheckpoints(task, instruction))
                }
            }
            when (outcome) {
                Outcome.CHECKPOINTED -> {
                    if (!stopRequested()) BackgroundTaskController(applicationContext).scheduleNext(taskId)
                    else notifier.clear(taskId)
                }
                Outcome.FINISHED -> notifier.showOutcome(taskId, BackgroundTaskNotifier.Companion.ResultKind.COMPLETE)
                Outcome.OWNER_STOPPED -> notifier.showOutcome(taskId, BackgroundTaskNotifier.Companion.ResultKind.PAUSED)
                Outcome.SKIPPED -> Unit
            }
            Result.success()
        } catch (e: CancellationException) {
            if (stopRequested() && store.pauseForOwnerStop(taskId, lease, expectedStepId))
                notifier.showOutcome(taskId, BackgroundTaskNotifier.Companion.ResultKind.PAUSED)
            else notifier.clear(taskId)
            currentCoroutineContext().ensureActive() // An external WorkManager cancel still propagates.
            if (!stopRequested()) throw e
            Result.success()
        } catch (e: Exception) {
            if (store.pause(taskId, lease, failureReason(e)))
                notifier.showOutcome(taskId, BackgroundTaskNotifier.Companion.ResultKind.FAILED)
            Result.failure()
        } finally {
            ScreenPolicy.removeStopListener(recordStop)
        }
    }

    private suspend fun executeVerifiedResearch(prompt: String): BackgroundTaskStore.Verified {
        val readWeb = ModelProviderFactory.createReadWebTool(SourceLedger(applicationContext.filesDir))
        val search = WebSearchNativeTool(tavilyKey = { GroqKeyStore(applicationContext, "tavily").read() })
        val tools = listOf<NativeTool>(search, readWeb)
        val permissions = tools.associate { it.definition.name to ToolPermission.READ_ONLY }
        val provider = ModelProviderFactory.create(applicationContext)
        val response = NativeToolOrchestrator(provider, tools, permissions).run(prompt)
        currentCoroutineContext().ensureActive()
        // Only this step's successful read_web_page observations supply permissible citations.
        return verifiedFinal(response.text, AnswerSourceFlow().sessionSources(response.toolResults))
    }
}
