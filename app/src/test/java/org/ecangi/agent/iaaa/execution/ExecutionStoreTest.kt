package org.ecangi.agent.iaaa.execution

import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.deepmemory.SecureJson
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

    @Test fun ambiguousPrimaryNeverPublishesAQueuedPredecessorOrCallsTheExecutor() = runBlocking {
        val file = File(tmp.root, "tasks.json")
        val prev = File(file.path + ".prev")
        val s = store()
        val t = s.create("save", "owner", listOf(steps().last()))
        assertNotNull(s.apply(t.id, Event.QUEUE))
        assertNotNull(s.apply(t.id, Event.START) { it.copy(lease = "old-worker", leaseAt = clock) })
        val older = prev.readBytes()
        val row = org.json.JSONArray(SecureJson.decode(older)).getJSONObject(0)
        assertEquals(State.QUEUED.name, row.getString("state"))
        var calls = 0
        suspend fun assertBlocked() {
            val error = runCatching {
                TaskRunner.advance(store(), t.id, "new-worker", TaskRunner.Env(attended = true, stopped = false, now = clock)) { _, _ ->
                    calls++
                    true to "synthetic"
                }
            }.exceptionOrNull()
            assertTrue(error.toString(), error is SecureJson.Damaged)
            assertTrue(runCatching { store().all() }.exceptionOrNull() is SecureJson.Damaged)
            assertTrue(runCatching { store().create("replacement", "owner", steps()) }.exceptionOrNull() is SecureJson.Damaged)
            assertArrayEquals(older, prev.readBytes())
            assertEquals(0, calls)
        }
        file.writeText("[{}]")
        assertBlocked()
        assertEquals("[{}]", file.readText())
        assertTrue(file.delete())
        assertBlocked()
        assertFalse(file.exists())
    }

    @Test fun emptyArrayWithTrailingBytesIsNotAnEmptyStore() {
        val file = File(tmp.root, "tasks.json").apply { writeText("[] unreadable-tail") }
        assertTrue(runCatching { store().all() }.exceptionOrNull() is SecureJson.Damaged)
        assertEquals("[] unreadable-tail", file.readText())
    }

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

    /** GPT audit T7-001: a finished task another task needs is neither pruned nor deletable. */
    @Test fun aNeededFinishedTaskIsKept() {
        val s = store()
        val a = s.create("first", "o", steps())
        s.apply(a.id, Event.CANCEL, "x")
        val b = s.create("second", "o", steps(), dependsOn = listOf(a.id))
        assertFalse(s.delete(a.id))
        repeat(ExecutionStore.MAX_FINISHED + 3) { s.create("n$it", "o", steps()).also { t -> s.apply(t.id, Event.CANCEL, "x") } }
        assertNotNull(s.get(a.id)); assertNotNull(s.get(b.id))
        s.apply(b.id, Event.CANCEL, "x")
        assertTrue(s.delete(a.id))
    }

    /** GPT audit T7-004: a goal plan is saved whole, already linked, in one write. */
    @Test fun aGoalPlanIsSavedWhole() {
        val s = store()
        val made = s.createAll(listOf(ExecutionStore.Spec("collect", steps(), TaskOrder.NORMAL, emptyList()),
            ExecutionStore.Spec("compare", steps(), TaskOrder.HIGH, listOf(0))), "o", "goal-9", 2, 99L) { it.goal == "compare" }
        assertEquals(2, s.all().size)
        assertEquals(listOf(made[0].id), s.get(made[1].id)!!.dependsOn)
        assertEquals(State.QUEUED, s.get(made[0].id)!!.state); assertEquals(State.WAITING_FOR_APPROVAL, s.get(made[1].id)!!.state)
        assertEquals(2, s.get(made[1].id)!!.planVersion); assertEquals("goal-9", s.get(made[0].id)!!.goalId)
    }

    /** Re-audit R-T7-01: replanning is one transaction, refused while a step of the goal may be acting. */
    @Test fun replanningIsOneTransaction() {
        val s = store()
        val v1 = s.createAll(listOf(ExecutionStore.Spec("a", steps(), TaskOrder.NORMAL, emptyList()),
            ExecutionStore.Spec("b", steps(), TaskOrder.NORMAL, emptyList())), "o", "G", 1, null) { false }
        s.apply(v1[0].id, Event.START, "worker")
        assertNull(s.replacePlan(listOf(ExecutionStore.Spec("c", steps(), TaskOrder.NORMAL, emptyList())), "o", "G", 2, null) { false })
        assertEquals(State.QUEUED, s.get(v1[1].id)!!.state)                                  // nothing changed
        s.apply(v1[0].id, Event.CANCEL, "x")
        val v2 = s.replacePlan(listOf(ExecutionStore.Spec("c", steps(), TaskOrder.NORMAL, emptyList())), "o", "G", 2, null) { false }!!
        assertEquals(State.CANCELLED, s.get(v1[1].id)!!.state); assertEquals(2, s.get(v2[0].id)!!.planVersion)
    }

    /** PR #8 A-01: the store itself refuses to start a task whose earlier task is not done and proven. */
    @Test fun theStoreRefusesToStartATaskThatIsNotReady() {
        val s = store()
        val made = s.createAll(listOf(ExecutionStore.Spec("a", steps(), TaskOrder.NORMAL, emptyList()),
            ExecutionStore.Spec("b", steps(), TaskOrder.NORMAL, listOf(0))), "o", "G", 1, null) { false }
        assertNull(s.apply(made[1].id, Event.START, "worker"))
        assertNotNull(s.apply(made[0].id, Event.START, "worker"))
    }

    /** PR #8 A-07 + review: the current plan's evidence is kept and protected; replaced plans' evidence is not kept forever. */
    @Test fun goalEvidenceIsKeptButBounded() {
        val s = store()
        val v1 = s.createAll(listOf(ExecutionStore.Spec("a", steps(), TaskOrder.NORMAL, emptyList())), "o", "G", 1, null) { false }
        s.apply(v1[0].id, Event.CANCEL, "x")
        val v2 = s.replacePlan(listOf(ExecutionStore.Spec("b", steps(), TaskOrder.NORMAL, emptyList())), "o", "G", 2, null) { false }!!
        s.apply(v2[0].id, Event.CANCEL, "x")
        assertFalse(s.delete(v2[0].id))                                     // current plan: protected
        assertTrue(s.delete(v1[0].id))                                      // replaced plan: he may delete it
        repeat(ExecutionStore.MAX_FINISHED + 3) { s.create("n$it", "o", steps()).also { t -> s.apply(t.id, Event.CANCEL, "x") } }
        assertNotNull(s.get(v2[0].id))
        assertNull(s.replacePlan(listOf(ExecutionStore.Spec("c", steps(), TaskOrder.NORMAL, emptyList())), "o", "G", 2, null) { false })  // stale version
    }
}
