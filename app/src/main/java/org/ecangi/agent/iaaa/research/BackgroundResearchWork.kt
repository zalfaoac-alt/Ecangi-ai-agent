package org.ecangi.agent.iaaa.research

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.ecangi.agent.iaaa.BackgroundTaskStore
import org.ecangi.agent.iaaa.modules.WorkLease
import org.ecangi.agent.iaaa.requireDispatchAuthority
import org.ecangi.agent.iaaa.selfcheck.SelfCheckBoundary

/** One typed research task: claim, run under its lease, persist its report once. */
internal object BackgroundResearchWork {
    /** INTERRUPTED: a call was cut; the task waits its turn again and goes on from its saved steps. */
    enum class Outcome { SKIPPED, PAUSED, INTERRUPTED, FINISHED }

    data class Claim(val taskId: String, val workerId: String, val expectedStep: String)

    suspend fun advance(store: BackgroundTaskStore, claim: Claim,
                        authority: () -> Boolean, onStart: (BackgroundTaskStore.Task) -> Unit = {},
                        execute: suspend (BackgroundTaskStore.Task, () -> Boolean) -> ResearchTaskReport): Outcome {
        val (taskId, workerId, expectedStep) = claim
        val blocked = SelfCheckBoundary.effectsBlocked(kotlin.coroutines.coroutineContext) ||
            store.get(taskId)?.research == null
        val step = if (blocked) null else store.begin(taskId, workerId, expectedStep)
        if (step == null) return Outcome.SKIPPED
        val task = requireNotNull(store.get(taskId))
        val owns = {
            held(store, taskId, workerId, step.id) && runCatching(authority).getOrDefault(false)
        }
        return runCatching {
            withContext(WorkLease.joined(owns)) {
                requireDispatchAuthority()
                onStart(task)
                val report = execute(task, owns)
                requireDispatchAuthority()
                if (store.completeResearch(taskId, workerId, step.id, report)) Outcome.FINISHED else Outcome.SKIPPED
            }
        }.getOrElse { error ->
            when (error) {
                is BackgroundResearchJournal.Blocked ->
                    if (error.code == BackgroundResearchJournal.INTERRUPTED) again(store, taskId, workerId)
                    else pause(store, taskId, workerId, error.code)
                is CancellationException -> {
                    currentCoroutineContext().ensureActive()
                    when {
                        !held(store, taskId, workerId, step.id) -> Outcome.SKIPPED
                        !owns() -> pause(store, taskId, workerId, "RESEARCH_AUTHORITY_CHANGED")
                        // Something else stopped this one call; the worker itself is still running.
                        else -> again(store, taskId, workerId)
                    }
                }
                is Exception -> pause(store, taskId, workerId, "RESEARCH_FAILED_" + error.javaClass.simpleName)
                else -> throw error
            }
        }
    }

    private fun held(store: BackgroundTaskStore, taskId: String, workerId: String, stepId: String) =
        store.get(taskId)?.let { current ->
            current.state == BackgroundTaskStore.State.RUNNING && current.lease == workerId &&
                current.steps.getOrNull(current.next)?.id == stepId
        } == true

    private fun again(store: BackgroundTaskStore, taskId: String, workerId: String): Outcome =
        if (store.requeue(taskId, workerId)) Outcome.INTERRUPTED else Outcome.SKIPPED

    private fun pause(store: BackgroundTaskStore, taskId: String, workerId: String, code: String): Outcome =
        if (store.pause(taskId, workerId, code)) Outcome.PAUSED else Outcome.SKIPPED
}
