package org.ecangi.agent.iaaa

import java.io.File
import org.ecangi.agent.iaaa.research.ResearchTaskSpec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** A research is announced as scheduled only when Android really holds it. */
class ResearchTaskSchedulingTest {
    @get:Rule val folder = TemporaryFolder()
    private val store get() = BackgroundTaskStore(folder.root)
    private val spec = ResearchTaskSpec("123e4567-e89b-12d3-a456-426614174000", "Jobs in Beirut", null, "a".repeat(64))
    private var accepts = true
    private val active = mutableSetOf<String>()
    private val scheduler = object : BackgroundTaskController.Scheduler {
        override fun enqueue(taskId: String, append: Boolean) { if (accepts) active += taskId }
        override fun cancel(taskId: String) { active.remove(taskId) }
        override fun isActive(taskId: String) = taskId in active
    }
    private fun scheduling(allowed: String? = spec.policyToken) = ResearchTaskScheduling(store, scheduler,
        File(folder.root, "journals"), { store.cancel(it) }) { allowed }

    @Test fun aRefusedScheduleIsNotAnnounced() {
        accepts = false
        assertFalse(scheduling().createResearch(spec).scheduled)
        accepts = true
        assertTrue(scheduling().createResearch(spec).scheduled)
        assertEquals(1, store.list().size)
    }

    @Test fun permissionWithdrawnWhileSchedulingEndsTheTask() {
        var checks = 0
        val receipt = scheduling().createResearch(spec) { ++checks < 2 }
        assertFalse(receipt.scheduled)
        assertEquals(BackgroundTaskStore.State.CANCELLED, store.get(receipt.taskId)?.state)
    }

    @Test fun onlyADamagedRecordNeedsANewRequest() {
        fun needsNew(code: String?) = researchReviewRequired(
            BackgroundTaskStore.Task("t", BackgroundTaskStore.State.PAUSED,
            emptyList(), errorCode = code, research = spec))
        listOf("RESEARCH_REPLAY_MISMATCH", "RESEARCH_EARLIER_VERSION", "RESEARCH_JOURNAL_MISSING")
            .forEach { assertTrue(it, needsNew(it)) }
        listOf(null, "RESEARCH_OUTCOME_UNKNOWN", "RESEARCH_AUTHORITY_CHANGED", "RESEARCH_FAILED_IOException")
            .forEach { assertFalse(it.toString(), needsNew(it)) }
    }

    /** Paused before the update for a lost connection: «resume» cannot help, and the task then says what does. */
    @Test fun aResearchPausedBeforeTheUpdateSaysAfterResumeThatItMustBeAskedAnew() {
        val controller = BackgroundTaskController(store, scheduler, File(folder.root, "journals")) { spec.policyToken }
        val id = controller.createResearch(spec).taskId
        active.clear()
        store.begin(id, "w")
        assertTrue(store.pause(id, "w", "RESEARCH_OUTCOME_UNKNOWN"))
        val record = File(folder.root, "journals/$id.json")
        record.writeText(record.readText().replace(ResearchTaskSpec.JOURNAL_VERSION, "research-replay-v1"))
        assertFalse(controller.resume(id))
        val task = requireNotNull(store.get(id))
        assertEquals("RESEARCH_EARLIER_VERSION", task.errorCode)
        assertEquals(BackgroundTaskStore.State.PAUSED, task.state)
        assertTrue(researchReviewRequired(task))
        assertTrue(active.isEmpty())
    }

    /** What a deleted research had read does not stay behind on the phone. */
    @Test fun deletingAResearchLeavesNothingOfItsRecord() {
        val journals = File(folder.root, "journals")
        val controller = BackgroundTaskController(store, scheduler, journals)
        val id = controller.createResearch(spec).taskId
        File(journals, "other.json").writeText("kept")
        assertTrue(journals.list().orEmpty().any { it.startsWith(id) })
        assertTrue(controller.delete(id))
        assertEquals(listOf("other.json"), journals.list().orEmpty().toList())
        assertTrue(store.list().isEmpty())
    }

    @Test fun aManualTaskNeedsNoResearchPermission() {
        assertTrue(scheduling(allowed = null).mayGoOn(store.create(listOf("step"))))
    }
}
