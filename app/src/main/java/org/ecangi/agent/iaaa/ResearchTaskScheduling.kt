package org.ecangi.agent.iaaa

import java.io.File
import org.ecangi.agent.iaaa.research.BackgroundResearchJournal
import org.ecangi.agent.iaaa.research.ResearchScheduleReceipt
import org.ecangi.agent.iaaa.research.ResearchTaskSpec

/** Durable public research scheduling is independent of manual multi-step task scheduling. */
internal class ResearchTaskScheduling(private val store: BackgroundTaskStore,
    private val scheduler: BackgroundTaskController.Scheduler, private val journalRoot: File?,
    private val stop: (String) -> Boolean) {
    fun createResearch(spec: ResearchTaskSpec, permitted: () -> Boolean = { true }): ResearchScheduleReceipt {
        require(permitted()) { "research authority revoked" }
        val root = requireNotNull(journalRoot)
        val (task, _) = store.reserveResearch(spec) { id ->
            BackgroundResearchJournal(File(root, "$id.json"), id, ResearchTaskSpec.JOURNAL_VERSION) { false }
                .initialize()
        }
        val scheduled = when {
            !permitted() -> { stop(task.id); false }
            task.state == BackgroundTaskStore.State.COMPLETED -> task.report != null
            task.state !in setOf(BackgroundTaskStore.State.QUEUED, BackgroundTaskStore.State.RUNNING) -> false
            scheduler.hasResearchWork(task.id) -> true
            task.state == BackgroundTaskStore.State.RUNNING -> false
            else -> runCatching { scheduler.enqueueResearch(task.id) }.getOrDefault(false)
        }
        val finalized = permitted().also { if (!it) stop(task.id) }
        val current = store.get(task.id)?.state
        return ResearchScheduleReceipt(task.id, scheduled && finalized && current in
            setOf(BackgroundTaskStore.State.RUNNING, BackgroundTaskStore.State.QUEUED, BackgroundTaskStore.State.COMPLETED))
    }

}

/** Unknown external results are not retryable by reopening the same job. */
internal fun researchReviewRequired(task: BackgroundTaskStore.Task): Boolean =
        task.research != null && task.errorCode?.let {
            it == "RESEARCH_OUTCOME_UNKNOWN" || it == "RESEARCH_REPLAY_MISMATCH" ||
                it == "RESEARCH_AUTHORITY_CHANGED" || it.startsWith("RESEARCH_JOURNAL_")
        } == true

fun BackgroundTaskController.createResearch(spec: ResearchTaskSpec,
    permitted: () -> Boolean = { true }): ResearchScheduleReceipt = researchScheduling.createResearch(spec, permitted)
