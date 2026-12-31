package org.ecangi.agent.iaaa.execution

import org.ecangi.agent.iaaa.deepmemory.DeviceKey
import org.ecangi.agent.iaaa.execution.TaskMachine.Event
import org.ecangi.agent.iaaa.execution.TaskMachine.State
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import javax.crypto.spec.SecretKeySpec

/** Independent workflow table: each state gets only contract-authorized events.
 * Compare every event to the machine and actual reopened encrypted store (read-only synthetic step).
 * This doesn't pretend raw state transitions prove actual tool effects or approval. */
class TaskLifecycleModelWitnessTest {
    @get:Rule val tmp = TemporaryFolder()
    private val model: Map<State, Map<Event,State>> = mapOf(
        State.CREATED to mapOf(Event.PLAN_READY to State.PLANNED, Event.CANCEL to State.CANCELLED),
        State.PLANNED to mapOf(Event.NEEDS_APPROVAL to State.WAITING_FOR_APPROVAL, Event.QUEUE to State.QUEUED,
            Event.PAUSE to State.PAUSED, Event.CANCEL to State.CANCELLED),
        State.WAITING_FOR_APPROVAL to mapOf(Event.APPROVED to State.QUEUED, Event.DENIED to State.CANCELLED,
            Event.CANCEL to State.CANCELLED),
        State.QUEUED to mapOf(Event.START to State.RUNNING, Event.NEEDS_APPROVAL to State.WAITING_FOR_APPROVAL,
            Event.ALL_DONE to State.VERIFYING, Event.RESOURCE_MISSING to State.WAITING_FOR_RESOURCE,
            Event.PAUSE to State.PAUSED, Event.CANCEL to State.CANCELLED),
        State.RUNNING to mapOf(Event.NEEDS_APPROVAL to State.WAITING_FOR_APPROVAL, Event.STEP_DONE to State.QUEUED,
            Event.ALL_DONE to State.VERIFYING, Event.TRANSIENT_ERROR to State.RETRYING,
            Event.RESOURCE_MISSING to State.WAITING_FOR_RESOURCE,
            Event.GIVE_UP to State.FAILED, Event.LEASE_LOST to State.QUEUED, Event.PAUSE to State.PAUSED,
            Event.UNCERTAIN to State.OUTCOME_UNKNOWN, Event.CANCEL to State.CANCELLED),
        State.WAITING_FOR_RESOURCE to mapOf(Event.RESOURCE_BACK to State.QUEUED, Event.PAUSE to State.PAUSED,
            Event.CANCEL to State.CANCELLED),
        State.RETRYING to mapOf(Event.RETRY_DUE to State.QUEUED, Event.RESOURCE_MISSING to State.WAITING_FOR_RESOURCE,
            Event.GIVE_UP to State.FAILED, Event.PAUSE to State.PAUSED, Event.CANCEL to State.CANCELLED),
        State.PAUSED to mapOf(Event.RESUME to State.QUEUED, Event.UNCERTAIN to State.OUTCOME_UNKNOWN,
            Event.CANCEL to State.CANCELLED),
        State.VERIFYING to mapOf(Event.VERIFIED to State.COMPLETED, Event.FINISHED_UNVERIFIED to State.COMPLETED,
            Event.VERIFY_FAILED to State.FAILED, Event.GIVE_UP to State.FAILED, Event.LEASE_LOST to State.VERIFYING,
            Event.PAUSE to State.PAUSED, Event.CANCEL to State.CANCELLED),
        State.OUTCOME_UNKNOWN to mapOf(Event.UNCERTAIN to State.OUTCOME_UNKNOWN, Event.CANCEL to State.OUTCOME_UNKNOWN,
            Event.OWNER_CONFIRMED_DONE to State.QUEUED, Event.OWNER_RETRY to State.QUEUED),
        State.COMPLETED to emptyMap(), State.FAILED to emptyMap(), State.CANCELLED to emptyMap()
    )

    // Independent shortest paths from PLANNED. CREATED is internal before first durable write.
    private fun path(target: State): List<Event> {
        val queue = ArrayDeque<Pair<State,List<Event>>>()
        val seen = mutableSetOf<State>()
        queue.add(State.PLANNED to emptyList())
        while (queue.isNotEmpty()) {
            val (state,events) = queue.removeFirst()
            if (state == target) return events
            if (!seen.add(state)) continue
            model.getValue(state).forEach { (event,next) -> queue.add(next to (events+event)) }
        }
        error("Unreachable fixture state $target")
    }
    private fun compare(vararg states: State) {
        val old = DeviceKey.override
        DeviceKey.override = { SecretKeySpec(ByteArray(32) { 61 }, "AES") }
        try {
            val pairs = states.flatMap { state -> Event.values().map { state to it } }
            for ((state, event) in pairs) {
                val expected = model.getValue(state)[event]
                assertEquals("$state $event machine", expected, TaskMachine.next(state,event))
                if (state == State.CREATED) continue
                val file = File(tmp.newFolder(), "tasks.json")
                val first = ExecutionStore(file) { 10_000L }
                val task = first.create("synthetic workflow", "fixture", listOf(
                    ExecutionStore.Step("read", "calculate", "arithmetic", "{}", "fixture")))
                path(state).forEach { e -> assertNotNull("fixture path $state $e",
                    ExecutionStore(file) { 10_000L }.apply(task.id,e)) }
                val before = checkNotNull(ExecutionStore(file) { 10_000L }.get(task.id))
                assertEquals(state,before.state)
                val result = ExecutionStore(file) { 10_000L }.apply(task.id,event)
                val after = checkNotNull(ExecutionStore(file) { 10_000L }.get(task.id))
                if (expected == null) {
                    assertNull("$state $event refusal",result)
                    assertEquals("refused event must not alter persisted state",before,after)
                } else {
                    assertEquals("$state $event durable",expected,after.state)
                    assertEquals("one accepted transition",before.audit.size+1,after.audit.size)
                    assertEquals("persisted final receipt",result,after)
                }
            }
        } finally { DeviceKey.override = old }
    }

    @Test fun creationAndPlanningTransitions() = compare(State.CREATED, State.PLANNED)
    @Test fun waitingApprovalCannotBeSkipped() = compare(State.WAITING_FOR_APPROVAL)
    @Test fun queuedStateContract() = compare(State.QUEUED)
    @Test fun runningReadStateContract() = compare(State.RUNNING)
    @Test fun resourceWaitContract() = compare(State.WAITING_FOR_RESOURCE)
    @Test fun retryContract() = compare(State.RETRYING)
    @Test fun pausedStateContract() = compare(State.PAUSED)
    @Test fun verificationStateContract() = compare(State.VERIFYING)
    @Test fun uncertainStateContractAndReopening() = compare(State.OUTCOME_UNKNOWN)
    @Test fun terminalStatesAreAbsorbingEvenAfterReopen() = compare(State.COMPLETED,State.FAILED,State.CANCELLED)
}
