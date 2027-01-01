package org.ecangi.agent.cleanv2.components

import org.ecangi.agent.cleanv2.speaking
import org.ecangi.agent.iaaa.BackgroundTaskStore
import org.ecangi.agent.iaaa.BackgroundTaskController
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BackgroundTasksPanelTest {
    @get:Rule val folder = TemporaryFolder()
    private fun task(state: BackgroundTaskStore.State) = BackgroundTaskStore.Task(
        state.name, state, listOf(BackgroundTaskStore.Step("step", "synthetic instruction")))

    @Test fun incompletePanelExcludesCompletedAndCancelledTasks() {
        val list = BackgroundTaskStore.State.values().map(::task)
        assertEquals(setOf("QUEUED", "RUNNING", "PAUSED"),
            incompleteTasks(list).map { it.id }.toSet())
        assertEquals(listOf("COMPLETED"), completedTasks(list).map { it.id })
        assertEquals(listOf("CANCELLED"), cancelledTasks(list).map { it.id })
    }

    @Test fun deletionRequiresExplicitConfirmation() {
        assertNull(approvedDeletionId("task-1", false))
        assertNull(approvedDeletionId(null, true))
        assertEquals("task-1", approvedDeletionId("task-1", true))
    }

    @Test fun backgroundWorkNeverLocksConversationInputOrNormalStop() {
        val store = BackgroundTaskStore(folder.root)
        val cancelled = mutableListOf<String>()
        val scheduler = object : BackgroundTaskController.Scheduler {
            override fun enqueue(taskId: String, append: Boolean) { }
            override fun cancel(taskId: String) { cancelled += taskId }
            override fun isActive(taskId: String) = true
        }
        val controller = BackgroundTaskController(store, scheduler)
        val task = controller.create("step one\nstep two")
        requireNotNull(store.begin(task.id, "worker-1"))
        assertFalse(conversationBusy(false, controller.all()))
        assertTrue(conversationBusy(true, controller.all()))
        var normalStops = 0
        stopNormalConversation { normalStops++ }
        assertEquals(1, normalStops)
        assertTrue(cancelled.isEmpty())
        assertEquals(BackgroundTaskStore.State.RUNNING, store.get(task.id)!!.state)
    }

    @Test fun cancelledTasksAreListedSeparatelyWithSavedCompletedSteps() {
        val store = BackgroundTaskStore(folder.root) { 1_700_000_000_000L }
        val task = store.create(listOf("original first line", "original second line"))
        val first = requireNotNull(store.begin(task.id, "worker-1"))
        val verified = BackgroundTaskStore.Verified(listOf(BackgroundTaskStore.Citation(
            "First synthetic evidence statement.", "First synthetic evidence statement.",
            "123e4567-e89b-12d3-a456-426614174000")), 0)
        assertTrue(store.complete(task.id, "worker-1", first.id, verified))
        requireNotNull(store.begin(task.id, "worker-2"))
        assertTrue(store.cancel(task.id))
        val persisted = BackgroundTaskStore(folder.root).list()
        assertEquals(1, cancelledTasks(persisted).size)
        assertTrue(incompleteTasks(persisted).isEmpty())
        val saved = cancelledTasks(persisted).single()
        assertEquals("original first line", saved.steps[0].instruction)
        assertEquals("First synthetic evidence statement.", saved.steps[0].answer)
        assertEquals(1_700_000_000_000L, saved.steps[0].completedAt)
        assertEquals("original second line", saved.steps[1].instruction)
        assertNull(saved.steps[1].answer)
    }

    @Test fun stopFeedbackOnlyAppearsAfterSuccessfulStop() {
        assertNull(stopFeedback(false))
        assertEquals("تم إيقاف المهمة", speaking("ar") { stopFeedback(true) })
        assertEquals("Task stopped", speaking("en") { stopFeedback(true) })
    }

    @Test fun timestampLabelUsesStoredCompletionNotCurrentTime() {
        val first = completedAtLabel(1_700_000_000_000L)
        assertNotNull(first)
        assertEquals(first, completedAtLabel(1_700_000_000_000L))
        assertNotEquals(first, completedAtLabel(1_700_000_600_000L))
        assertNull(completedAtLabel(null))
    }

    @Test fun cancelledTaskHasTitleEvenBeforeAnyStepCompletes() {
        val task = BackgroundTaskStore.Task("id", BackgroundTaskStore.State.CANCELLED,
            listOf(BackgroundTaskStore.Step("s1", "First line of planned task"),
                BackgroundTaskStore.Step("s2", "Second line")))
        assertEquals("First line of planned task", taskTitle(task))
        assertEquals(listOf(task), cancelledTasks(listOf(task)))
        assertEquals(0, task.next)
        assertTrue(task.steps.all { it.state == BackgroundTaskStore.StepState.PENDING })
    }

    @Test fun checkpointRendersCompletionTimeButNotChatTimestamp() {
        assertFalse(checkpointShowsChatTimestamp())
        assertFalse(shouldShowTimestamp(checkpointShowsChatTimestamp()))
        assertNotNull(completedAtLabel(1_700_000_000_000L))
    }

    @Test fun everyStateHasWordsAndNoCodeName() {
        listOf("ar", "en", "fr").forEach { language -> speaking(language) {
            val words = BackgroundTaskStore.State.entries.map(::stateWords)
            assertEquals(words.size, words.toSet().size)
            BackgroundTaskStore.State.entries.forEach { assertEquals(false, it.name in words) }
        } }
    }

    /** A limit he set, an empty account and a refused key each say what he can do, not that the line was cut. */
    @Test fun everyReasonOfAPauseHasItsOwnWords() {
        listOf("ar", "en", "fr").forEach { language -> speaking(language) {
            val words = listOf("RESEARCH_BUDGET_REACHED", "RESEARCH_CREDIT_ENDED", "RESEARCH_KEY_REFUSED",
                "RESEARCH_OUTCOME_UNKNOWN", "RESEARCH_AUTHORITY_CHANGED", "RESEARCH_EARLIER_VERSION",
                "RESEARCH_REPLAY_MISMATCH").map { code ->
                requireNotNull(pauseWords(BackgroundTaskStore.Task("id", BackgroundTaskStore.State.PAUSED,
                    listOf(BackgroundTaskStore.Step("s1", "x")), errorCode = code)))
            }
            assertEquals(words.size, words.toSet().size)
            assertFalse(words.any { "RESEARCH" in it })
        } }
    }

    @Test fun aRefusedDeletionIsToldAndDoesNotCloseEagle() {
        assertFalse(attempted { throw java.io.IOException("storage") })
        assertFalse(attempted { false })
        assertTrue(attempted { true })
    }
}
