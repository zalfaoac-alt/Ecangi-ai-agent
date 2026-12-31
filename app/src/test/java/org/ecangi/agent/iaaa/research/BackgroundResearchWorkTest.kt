package org.ecangi.agent.iaaa.research

import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.BackgroundTaskStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** One run of a research task: who may run it, and in what state each ending leaves it. */
class BackgroundResearchWorkTest {
    @get:Rule val folder = TemporaryFolder()
    private val store get() = BackgroundTaskStore(folder.root)
    private val report = ResearchTaskReport("Report", null, false)
    private fun task() = store.reserveResearch(ResearchTaskSpec("123e4567-e89b-12d3-a456-426614174000", "Jobs", null,
        "a".repeat(64))) { }.first
    private suspend fun run(task: BackgroundTaskStore.Task, authority: () -> Boolean = { true },
                            work: suspend () -> ResearchTaskReport) = BackgroundResearchWork.advance(store,
        BackgroundResearchWork.Claim(task.id, "worker", task.steps.single().id), authority) { _, _ -> work() }

    @Test fun aFinishedResearchKeepsItsReport() = runBlocking {
        val task = task()
        assertEquals(BackgroundResearchWork.Outcome.FINISHED, run(task) { report })
        assertEquals(report, store.get(task.id)?.report)
    }

    @Test fun withoutPermissionNothingRunsAndTheReasonIsKept() = runBlocking {
        val task = task()
        var ran = false
        assertEquals(BackgroundResearchWork.Outcome.PAUSED, run(task, { false }) { ran = true; report })
        assertFalse(ran)
        assertEquals("RESEARCH_AUTHORITY_CHANGED", store.get(task.id)?.errorCode)
    }

    @Test fun anInterruptedRunGivesTheTaskBackAndABrokenRecordStopsIt() = runBlocking {
        val task = task()
        assertEquals(BackgroundResearchWork.Outcome.INTERRUPTED,
            run(task) { throw BackgroundResearchJournal.Blocked(BackgroundResearchJournal.INTERRUPTED) })
        assertEquals(BackgroundTaskStore.State.QUEUED, store.get(task.id)?.state)
        assertEquals(BackgroundResearchWork.Outcome.PAUSED,
            run(task) { throw BackgroundResearchJournal.Blocked("RESEARCH_JOURNAL_UNREADABLE") })
        assertEquals("RESEARCH_JOURNAL_UNREADABLE", store.get(task.id)?.errorCode)
    }

    @Test fun aTaskHeStoppedMeanwhilePublishesNothing() = runBlocking {
        val task = task()
        assertEquals(BackgroundResearchWork.Outcome.SKIPPED, run(task) { store.cancel(task.id); report })
        assertNull(store.get(task.id)?.report)
    }

    @Test fun anotherKindOfTaskIsNotTouched() = runBlocking {
        val manual = store.create(listOf("step"))
        assertEquals(BackgroundResearchWork.Outcome.SKIPPED, run(manual) { report })
        assertEquals(BackgroundTaskStore.State.QUEUED, store.get(manual.id)?.state)
    }
}
