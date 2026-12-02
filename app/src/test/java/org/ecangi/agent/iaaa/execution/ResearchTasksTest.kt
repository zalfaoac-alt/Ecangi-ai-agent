package org.ecangi.agent.iaaa.execution

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ResearchTasksTest {
    @get:Rule val folder = TemporaryFolder()
    private fun store() = ExecutionStore(File(folder.root, "tasks.json")) { 1_700_000_000_000L }

    @Test fun eachLineBecomesOneQueuedResearchStep() {
        val store = store()
        val task = ResearchTasks.create(store, "first line\n\nsecond line")
        assertEquals(TaskMachine.State.QUEUED, task.state)
        assertEquals(listOf("first line", "second line"), task.steps.map { ResearchStep.instruction(it) })
        assertTrue(task.steps.all { it.tool == ResearchStep.TOOL })
        assertTrue(ResearchTasks.isResearch(task))
    }

    @Test fun anEmptyOrTooLongPlanIsRefusedBeforeAnythingIsStored() {
        assertThrows(IllegalArgumentException::class.java) { ResearchStep.plan("   \n  ") }
        assertThrows(IllegalArgumentException::class.java) { ResearchStep.plan((1..13).joinToString("\n") { "line $it" }) }
    }

    @Test fun stopCancelsAndTheTaskIsListedAsCancelled() {
        val store = store()
        val task = ResearchTasks.create(store, "one")
        assertTrue(ResearchTasks.stop(store, task.id))
        assertEquals(TaskMachine.State.CANCELLED, store.get(task.id)?.state)
        assertEquals("cancelled", ResearchTasks.section(store.get(task.id)!!))
    }

    @Test fun deletingARunningOrQueuedTaskStopsItFirst() {
        val store = store()
        val task = ResearchTasks.create(store, "one")
        assertTrue(ResearchTasks.delete(store, task.id))
        assertNull(store.get(task.id))
        assertFalse(ResearchTasks.delete(store, task.id))
    }

    @Test fun phoneTasksAreNotListedAsResearch() {
        val store = store()
        val phone = store.create("phone goal", "owner words", listOf(ExecutionStore.Step("p", "call", "send_message", "{}", "check")))
        assertFalse(ResearchTasks.isResearch(phone))
        assertTrue(ResearchTasks.all(store).isEmpty())
    }
}
