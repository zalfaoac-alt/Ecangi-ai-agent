package org.ecangi.agent.iaaa.execution

import org.ecangi.agent.iaaa.execution.TaskMachine.Event
import org.ecangi.agent.iaaa.execution.TaskMachine.State
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ExecutionStoreTest {
    @get:Rule val tmp = TemporaryFolder()
    private var clock = 1000L
    private fun store() = ExecutionStore(File(tmp.root, "tasks.json")) { clock++ }
    private fun steps() = listOf(ExecutionStore.Step("a", "search", "web_search", "{\"query\":\"x\"}", "has results"),
        ExecutionStore.Step("b", "save", "save_to_file", "{}", "file exists"))

    @Test fun aTaskSurvivesAReopenWithItsAuditTrail() {
        val t = store().create("compare phones", "قارنلي التلفونات", steps())
        assertEquals(State.PLANNED, t.state)
        store().apply(t.id, Event.NEEDS_APPROVAL, "save_to_file needs one approval")
        store().apply(t.id, Event.APPROVED) { it.copy(approvedAt = clock) }
        val again = store().get(t.id)!!
        assertEquals(State.QUEUED, again.state); assertNotNull(again.approvedAt)
        assertEquals(listOf("PLAN_READY", "NEEDS_APPROVAL", "APPROVED"), again.audit.map { it.event })
        assertEquals("WAITING_FOR_APPROVAL", again.audit.last().from)
    }

    /** T7: goal, priority, dependencies and deadline survive a reopen. */
    @Test fun goalLinksSurviveAReopen() {
        val a = store().create("collect", "o", steps(), goalId = "goal-1")
        val b = store().create("compare", "o", steps(), "goal-1", TaskOrder.HIGH, listOf(a.id), 1234L)
        val again = store().get(b.id)!!
        assertEquals("goal-1", again.goalId); assertEquals(TaskOrder.HIGH, again.priority)
        assertEquals(listOf(a.id), again.dependsOn); assertEquals(1234L, again.deadline)
        assertEquals(TaskOrder.NORMAL, store().get(a.id)!!.priority); assertNull(store().get(a.id)!!.deadline)
    }

    @Test fun aMoveTheMachineRefusesIsNotSaved() {
        val s = store(); val t = s.create("g", "o", steps())
        assertNull(s.apply(t.id, Event.START) { it.copy(next = 1) })          // PLANNED cannot start
        val same = s.get(t.id)!!; assertEquals(State.PLANNED, same.state); assertEquals(0, same.next); assertEquals(1, same.audit.size)
        assertNull(s.apply("nope", Event.CANCEL))
    }

    @Test fun secretsAndLongOutputsAreNotKept() {
        val s = store(); val t = s.create("g", "o", steps())
        s.note(t.id, "step output") { it.copy(steps = it.steps.mapIndexed { i, st -> if (i == 0) st.copy(output = ExecutionStore.clean("x".repeat(5000), ExecutionStore.MAX_OUTPUT)) else st }) }
        assertEquals(ExecutionStore.MAX_OUTPUT, s.get(t.id)!!.steps[0].output.length)
        assertEquals("[hidden: looked like a secret]", ExecutionStore.clean("sk-abcdefghijklmnopqrstuvwxyz0123456789", 100))
    }

    @Test fun onlyFinishedTasksCanBeDeleted() {
        val s = store(); val t = s.create("g", "o", steps())
        assertFalse(s.delete(t.id))
        s.apply(t.id, Event.CANCEL, "owner"); assertTrue(s.delete(t.id)); assertTrue(s.all().isEmpty())
    }
}
