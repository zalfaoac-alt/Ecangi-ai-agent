package org.ecangi.agent.iaaa

import java.io.File
import org.ecangi.agent.iaaa.research.BackgroundResearchJournal
import org.ecangi.agent.iaaa.research.ResearchScheduleReceipt
import org.ecangi.agent.iaaa.research.ResearchTaskSpec

/** Durable public research scheduling is independent of manual multi-step task scheduling. */
internal class ResearchTaskScheduling(private val store: BackgroundTaskStore,
    private val scheduler: BackgroundTaskController.Scheduler, private val journalRoot: File?,
    private val stop: (String) -> Boolean,
    private val authority: (ResearchTaskSpec) -> String? = { it.policyToken }) {
    /** The owner pressed «resume»: that press is his permission, under what he allows now. */
    fun mayGoOn(task: BackgroundTaskStore.Task): Boolean {
        val spec = task.research ?: return true
        val token = if (researchReviewRequired(task)) null else authority(spec)
        val ready = token != null &&
            (journalRoot?.let { runCatching { journal(it, task.id).allowAnotherTry() }.isSuccess } ?: true)
        return token != null && ready && store.authorizeResearch(task.id, token)
    }

    private fun journal(root: File, id: String) =
        BackgroundResearchJournal(File(root, "$id.json"), id, ResearchTaskSpec.JOURNAL_VERSION) { false }

    fun createResearch(spec: ResearchTaskSpec, permitted: () -> Boolean = { true }): ResearchScheduleReceipt {
        require(permitted()) { "research authority revoked" }
        val root = requireNotNull(journalRoot)
        val (task, _) = store.reserveResearch(spec) { id ->
            journal(root, id).initialize()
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

/** Its record is damaged or no longer fits: it can only be asked for anew. A cut call or a Stop is no such damage. */
internal fun researchReviewRequired(task: BackgroundTaskStore.Task): Boolean =
        task.research != null && task.errorCode?.let {
            it == "RESEARCH_REPLAY_MISMATCH" || it == BackgroundResearchJournal.EARLIER_VERSION ||
                it.startsWith("RESEARCH_JOURNAL_")
        } == true

fun BackgroundTaskController.createResearch(spec: ResearchTaskSpec,
    permitted: () -> Boolean = { true }): ResearchScheduleReceipt = researchScheduling.createResearch(spec, permitted)
