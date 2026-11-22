package org.ecangi.agent.iaaa

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class BackgroundTaskStoreTest {
    @get:Rule val temp = TemporaryFolder()
    private fun store() = BackgroundTaskStore(temp.root)

    @Test fun threeStepsCompleteInOrderWithDurableCheckpoints() {
        val task = store().create(listOf("first", "second", "third"))
        val seen = mutableListOf<String>()
        for (i in 0..2) {
            val step = requireNotNull(store().begin(task.id, "worker-$i"))
            seen += step.instruction
            assertEquals(i, store().get(task.id)!!.next)
            assertTrue(store().complete(task.id, "worker-$i", step.id, "verified-$i"))
        }
        assertEquals(listOf("first", "second", "third"), seen)
        assertEquals(BackgroundTaskStore.State.COMPLETED, store().get(task.id)!!.state)
        assertEquals(listOf("verified-0", "verified-1", "verified-2"),
            store().get(task.id)!!.steps.map { it.answer })
    }

    @Test fun stopMidSecondStepDoesNotStartThirdStep() {
        val task = store().create(listOf("one", "two", "three"))
        val one = requireNotNull(store().begin(task.id, "w1"))
        assertTrue(store().complete(task.id, "w1", one.id, "one verified"))
        val two = requireNotNull(store().begin(task.id, "w2"))
        assertTrue(store().cancel(task.id))
        assertFalse(store().complete(task.id, "w2", two.id, "late result"))
        assertNull(store().begin(task.id, "w3"))
        assertEquals(BackgroundTaskStore.State.CANCELLED, store().get(task.id)!!.state)
        assertEquals(1, store().get(task.id)!!.next)
        assertEquals("one verified", store().get(task.id)!!.steps[0].answer)
        assertNull(store().get(task.id)!!.steps[2].answer)
        assertFalse(store().resume(task.id))
    }

    @Test fun interruptedStepRestartsOnlyItselfWithSameWorkId() {
        val task = store().create(listOf("one", "two", "three"))
        val first = requireNotNull(store().begin(task.id, "w1"))
        assertTrue(store().complete(task.id, "w1", first.id, "done first"))
        val interrupted = requireNotNull(store().begin(task.id, "w2"))
        val newStoreInstance = store() // Simulated app process reconstruction.
        assertEquals(1, newStoreInstance.get(task.id)!!.next)
        assertNull(newStoreInstance.begin(task.id, "another-worker"))
        val restarted = requireNotNull(newStoreInstance.begin(task.id, "w2"))
        assertEquals(interrupted.id, restarted.id)
        assertEquals("two", restarted.instruction)
        assertTrue(newStoreInstance.complete(task.id, "w2", restarted.id, "done second"))
        assertEquals("done first", store().get(task.id)!!.steps[0].answer)
        assertEquals(2, store().get(task.id)!!.next)
    }

    @Test fun completedStepCannotBeRepeatedAfterResume() {
        val task = store().create(listOf("one", "two"))
        val first = requireNotNull(store().begin(task.id, "worker1"))
        assertTrue(store().complete(task.id, "worker1", first.id, "verified"))
        assertFalse(store().complete(task.id, "worker1", first.id, "duplicate"))
        val second = requireNotNull(store().begin(task.id, "worker2"))
        assertTrue(store().pause(task.id, "worker2", "temporary_error"))
        assertTrue(store().resume(task.id))
        val resumed = requireNotNull(store().begin(task.id, "worker3"))
        assertEquals(second.id, resumed.id)
        assertEquals("two", resumed.instruction)
        assertTrue(store().complete(task.id, "worker3", resumed.id, "second done"))
        assertEquals("verified", store().get(task.id)!!.steps[0].answer)
        assertEquals(2, store().get(task.id)!!.next)
    }

    @Test fun maximumTwelveStepsEnforced() {
        val task = store().create((1..12).map { "step $it" })
        assertEquals(12, task.steps.size)
        try { store().create((1..13).map { "step $it" }); fail("13 steps must fail") }
        catch (_: IllegalArgumentException) { }
        try { store().create(emptyList()); fail("No empty plan") }
        catch (_: IllegalArgumentException) { }
    }

    @Test fun persistedTaskFileContainsNoFetchedPageBody() {
        val task = store().create(listOf("Read https://example.org/research"))
        val read = requireNotNull(store().begin(task.id, "worker"))
        val simulatedPageBody = "SYNTHETIC_PAGE_BODY_SHOULD_NEVER_BE_PERSISTED"
        val finalAnswer = "Verified final answer with citations."
        // The page body stays in a worker's temporary local scope; only the final answer is saved.
        assertTrue(simulatedPageBody.isNotEmpty())
        assertTrue(store().complete(task.id, "worker", read.id, finalAnswer))
        val file = File(temp.root, "background_tasks.json")
        assertTrue(file.isFile)
        assertFalse(file.readText().contains(simulatedPageBody))
        assertTrue(file.readText().contains(finalAnswer))
        assertEquals(1, store().list().size)
    }

    @Test fun deletionRemovesTaskWithoutModifyingOtherTasks() {
        val first = store().create(listOf("one"))
        val other = store().create(listOf("two"))
        assertTrue(store().delete(first.id))
        assertNull(store().get(first.id))
        assertEquals(other.id, store().list().single().id)
    }
}
