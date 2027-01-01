package org.ecangi.agent.iaaa.actions

import java.io.File
import java.time.LocalDateTime
import java.time.temporal.ChronoUnit
import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.BackgroundTaskStore
import org.ecangi.agent.iaaa.MemoryStore
import org.ecangi.agent.iaaa.SovereignMemory
import org.ecangi.agent.iaaa.actions.ActionUndo.Outcome
import org.ecangi.agent.iaaa.execution.ExecutionStore
import org.ecangi.agent.iaaa.execution.TaskMachine
import org.ecangi.agent.iaaa.overnight.OvernightStore
import org.ecangi.agent.iaaa.schedule.ScheduleStore
import org.ecangi.agent.iaaa.tools.ForgetNativeTool
import org.ecangi.agent.iaaa.tools.RememberNativeTool
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Each way back on the real stores. */
class UndoWaysTest {
    @get:Rule val folder = TemporaryFolder()
    private fun file(name: String) = File(folder.root, name)
    private fun at(hours: Long) = LocalDateTime.now().truncatedTo(ChronoUnit.MINUTES).plusHours(hours).toString()
    private fun turn(store: ScheduleStore) = { id: String, on: Boolean -> store.update(id) { it.copy(enabled = on) };
        Unit }

    @Test fun `a reminder is switched off and one that rang is left alone`() {
        val store = ScheduleStore(file("s.json"))
        val coming = store.add(false, at(2), "call")
        val rang = store.add(false, at(-2), "old").also { turn(store)(it.id, false) }   // as after its delivery
        assertEquals(Outcome.UNDONE, UndoWays.unschedule(store, coming.id, turn(store)))
        assertFalse(store.get(coming.id)!!.enabled)
        assertEquals(Outcome.TOO_LATE, UndoWays.unschedule(store, coming.id, turn(store)))
        assertEquals(Outcome.TOO_LATE, UndoWays.unschedule(store, rang.id, turn(store)))
        assertEquals(Outcome.TOO_LATE, UndoWays.unschedule(store, "none", turn(store)))
        val daily = store.add(true, "08:00", "news")
        assertEquals("a store that did not change is not a success", Outcome.FAILED,
            UndoWays.unschedule(store, daily.id) { _, _ -> })
    }

    @Test fun `a cancelled reminder comes back only while its hour is still ahead`() {
        val store = ScheduleStore(file("s.json"))
        val coming = store.add(false, at(2), "call")
        val passed = store.add(false, at(-2), "old")
        assertEquals("it is on already", Outcome.TOO_LATE, UndoWays.reschedule(store, coming.id, turn(store)))
        listOf(coming, passed).forEach { turn(store)(it.id, false) }
        assertEquals(Outcome.UNDONE, UndoWays.reschedule(store, coming.id, turn(store)))
        assertEquals(Outcome.TOO_LATE, UndoWays.reschedule(store, passed.id, turn(store)))
        assertFalse(store.get(passed.id)!!.enabled)
    }

    @Test fun `a corrected memory goes back to what it was`() = runBlocking {
        val memory = SovereignMemory(MemoryStore(file("m.json")), MemoryStore(file("t.json")))
        val tool = RememberNativeTool(memory)
        suspend fun save(value: String) = JSONObject(tool.execute(JSONObject().put("key", "city").put("value", value)))
        val first = save("Beirut")
        val second = save("Tripoli")
        assertEquals(first.getString("id"), second.getJSONArray("replaced").getString(0))
        assertEquals(Outcome.UNDONE, UndoWays.unremember(memory, second.getString("id"), listOf(first.getString("id"))))
        assertEquals(listOf("Beirut"), memory.recall("city").map { it.value })
        assertEquals(Outcome.TOO_LATE, UndoWays.unremember(memory, second.getString("id"), emptyList()))
    }

    @Test fun `what was forgotten comes back whole, never beside a newer value`() = runBlocking {
        val memory = SovereignMemory(MemoryStore(file("m.json")), MemoryStore(file("t.json")))
        memory.remember("city", "Beirut")
        val out = JSONObject(ForgetNativeTool(memory).execute(JSONObject().put("key", "city")))
        val ids = List(out.getJSONArray("ids").length()) { out.getJSONArray("ids").getString(it) }
        assertEquals(1, out.getInt("removed"))
        assertEquals(Outcome.UNDONE, UndoWays.remindAgain(memory, ids))
        assertEquals("Beirut", memory.recall("city").single().value)
        memory.forgetKey("city")
        memory.remember("city", "Tripoli")
        assertEquals(Outcome.TOO_LATE, UndoWays.remindAgain(memory, ids))
        assertEquals("Tripoli", memory.recall("city").single().value)
    }

    @Test fun `night work leaves the queue, and work that began does not`() {
        val tasks = BackgroundTaskStore(folder.newFolder("night"))
        val plan = OvernightStore(file("plan.json"))
        val waiting = tasks.create(listOf("read")).also { plan.enqueue(it.id) }
        assertEquals(Outcome.UNDONE, UndoWays.unqueue(tasks, plan, waiting.id))
        assertTrue(plan.snapshot().queue.isEmpty())
        assertEquals(Outcome.TOO_LATE, UndoWays.unqueue(tasks, plan, waiting.id))
        assertEquals(Outcome.TOO_LATE, UndoWays.unqueue(tasks, plan, "none"))
    }

    @Test fun `a task that did not start is withdrawn, one with a finished step is not`() {
        val store = ExecutionStore(file("x.json"))
        fun task() = store.create("goal", "words", listOf(ExecutionStore.Step("1", "a", "web_search", "{}", "c"),
            ExecutionStore.Step("2", "b", "save_to_file", "{}", "c")))
        val waiting = task().also { store.apply(it.id, TaskMachine.Event.NEEDS_APPROVAL) }
        assertEquals(Outcome.UNDONE, UndoWays.withdraw(store, waiting.id))
        val begun = task().also { t ->
            store.apply(t.id, TaskMachine.Event.QUEUE)
            store.apply(t.id, TaskMachine.Event.START)
            store.apply(t.id, TaskMachine.Event.STEP_DONE) { it.copy(steps = it.steps.mapIndexed { n, s ->
                if (n == 0) s.copy(state = ExecutionStore.StepState.DONE) else s }) }
        }
        assertEquals("it waits again, between two steps", TaskMachine.State.QUEUED, store.get(begun.id)!!.state)
        assertEquals(Outcome.TOO_LATE, UndoWays.withdraw(store, begun.id))
        assertEquals(TaskMachine.State.QUEUED, store.get(begun.id)!!.state)
    }
}
