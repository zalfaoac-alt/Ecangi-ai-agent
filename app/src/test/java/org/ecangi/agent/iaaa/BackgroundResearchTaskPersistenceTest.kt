package org.ecangi.agent.iaaa

import org.ecangi.agent.iaaa.research.ResearchTaskReport
import org.ecangi.agent.iaaa.research.ResearchTaskSpec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** Real encrypted task store and injected scheduling boundary; no Android or external provider in this test. */
class BackgroundResearchTaskPersistenceTest {
    @get:Rule val temporary = TemporaryFolder()
    private val spec = ResearchTaskSpec("123e4567-e89b-12d3-a456-426614174000",
        "Conduct a deep public research study of synthetic jobs.", "fixture", "a".repeat(64))
    private val journalRoot get() = File(temporary.root, "background-research")
    private fun store() = BackgroundTaskStore(temporary.root)
    private class Scheduler : BackgroundTaskController.Scheduler {
        val requests = mutableListOf<String>()
        val active = mutableSetOf<String>()
        var accept = true
        override fun enqueue(taskId: String, append: Boolean) { requests += taskId; if (accept) active += taskId }
        override fun cancel(taskId: String) { active.remove(taskId) }
        override fun isActive(taskId: String) = taskId in active
    }

    @Test fun sameTurnCreatesOneDurableResearchTaskAndOneSchedulingReceipt() {
        val scheduler = Scheduler()
        val manual = store().create(listOf("manual step"))
        val controller = BackgroundTaskController(store(), scheduler, journalRoot)
        val first = controller.createResearch(spec)
        val second = BackgroundTaskController(store(), scheduler, journalRoot).createResearch(spec)
        assertTrue(first.scheduled)
        assertEquals(first.taskId, second.taskId)
        assertEquals(listOf(first.taskId), scheduler.requests)
        val saved = requireNotNull(store().get(first.taskId))
        assertEquals(spec, saved.research)
        assertEquals(spec.question, saved.steps.single().instruction)
        assertTrue(File(journalRoot, "${first.taskId}.json").isFile)
        assertEquals(manual, store().get(manual.id))
    }

    @Test fun unconfirmedSchedulerCannotClaimQueuedAndRetryKeepsSameTask() {
        val scheduler = Scheduler().apply { accept = false }
        val controller = BackgroundTaskController(store(), scheduler, journalRoot)
        val first = controller.createResearch(spec)
        assertFalse(first.scheduled)
        assertNotNull(store().get(first.taskId))
        scheduler.accept = true
        val second = controller.createResearch(spec)
        assertTrue(second.scheduled)
        assertEquals(first.taskId, second.taskId)
        assertEquals(1, store().list().size)
    }

    @Test fun sameOriginCannotBeReusedForChangedRequestOrRestartAfterStop() {
        val scheduler = Scheduler()
        val controller = BackgroundTaskController(store(), scheduler, journalRoot)
        val first = controller.createResearch(spec)
        assertTrue(runCatching { controller.createResearch(spec.copy(question = "Different research.")) }.isFailure)
        assertTrue(controller.stop(first.taskId))
        val repeated = controller.createResearch(spec)
        assertFalse(repeated.scheduled)
        assertEquals(first.taskId, repeated.taskId)
        assertEquals(1, scheduler.requests.size)
        assertEquals(BackgroundTaskStore.State.CANCELLED, store().get(first.taskId)?.state)
    }

    @Test fun typedReportPersistsPartialResultWithoutMisrepresentingGoalCompletion() {
        val controller = BackgroundTaskController(store(), Scheduler(), journalRoot)
        val receipt = controller.createResearch(spec)
        val step = requireNotNull(store().begin(receipt.taskId, "worker"))
        val report = ResearchTaskReport("Partial result: salary evidence unavailable.", null, false)
        assertTrue(store().completeResearch(receipt.taskId, "worker", step.id, report))
        val restored = requireNotNull(store().get(receipt.taskId))
        assertEquals(report, restored.report)
        assertFalse(restored.report!!.assessedComplete)
        assertEquals(BackgroundTaskStore.State.COMPLETED, restored.state)
        assertFalse(store().completeResearch(receipt.taskId, "worker", step.id, report))
    }

    private fun paused(controller: BackgroundTaskController, scheduler: Scheduler, code: String): String {
        val receipt = controller.createResearch(spec)
        requireNotNull(store().begin(receipt.taskId, "worker"))
        assertTrue(store().pause(receipt.taskId, "worker", code))
        scheduler.active.clear()
        return receipt.taskId
    }

    /** Opening Eagle never restarts it; his own press does. */
    @Test fun aGivenUpResearchGoesOnOnlyWhenTheOwnerAsks() {
        val scheduler = Scheduler()
        val controller = BackgroundTaskController(store(), scheduler, journalRoot)
        val id = paused(controller, scheduler, "RESEARCH_OUTCOME_UNKNOWN")
        controller.recoverAbandoned()
        assertEquals(1, scheduler.requests.size)
        assertEquals(BackgroundTaskStore.State.PAUSED, store().get(id)?.state)
        assertTrue(controller.resume(id))
        assertEquals(listOf(id, id), scheduler.requests)
        assertEquals(BackgroundTaskStore.State.QUEUED, store().get(id)?.state)
    }

    @Test fun afterAStopItGoesOnUnderTheChoicesHeHasNowAndNotWhileTheyForbidIt() {
        val scheduler = Scheduler()
        var allowed: String? = null
        val controller = BackgroundTaskController(store(), scheduler, journalRoot) { allowed }
        val id = paused(controller, scheduler, "RESEARCH_AUTHORITY_CHANGED")
        assertFalse("Private mode is on, or the service is stopped", controller.resume(id))
        assertEquals(BackgroundTaskStore.State.PAUSED, store().get(id)?.state)
        allowed = "b".repeat(64)
        assertTrue(controller.resume(id))
        assertEquals("b".repeat(64), store().get(id)?.research?.policyToken)
        assertEquals(spec.question, store().get(id)?.research?.question)
    }

    @Test fun aDamagedRecordIsNeverResumed() {
        listOf("RESEARCH_REPLAY_MISMATCH", "RESEARCH_JOURNAL_UNREADABLE").forEach { code ->
            val scheduler = Scheduler()
            val controller = BackgroundTaskController(store(), scheduler, journalRoot)
            val receipt = controller.createResearch(spec.copy(turnId = java.util.UUID.randomUUID().toString()))
            requireNotNull(store().begin(receipt.taskId, "worker"))
            assertTrue(store().pause(receipt.taskId, "worker", code))
            assertFalse(controller.resume(receipt.taskId))
        }
        val scheduler = Scheduler()
        val controller = BackgroundTaskController(store(), scheduler, journalRoot)
        val id = paused(controller, scheduler, "RESEARCH_OUTCOME_UNKNOWN")
        File(journalRoot, "$id.json").writeText("damaged")
        assertFalse(controller.resume(id))
    }

    @Test fun revokedWorkerCannotPublishResearchReport() {
        val controller = BackgroundTaskController(store(), Scheduler(), journalRoot)
        val receipt = controller.createResearch(spec)
        val step = requireNotNull(store().begin(receipt.taskId, "worker"))
        assertTrue(controller.stop(receipt.taskId))
        assertFalse(store().completeResearch(receipt.taskId, "worker", step.id,
            ResearchTaskReport("late", null, false)))
        assertEquals(null, store().get(receipt.taskId)?.report)
    }
}
