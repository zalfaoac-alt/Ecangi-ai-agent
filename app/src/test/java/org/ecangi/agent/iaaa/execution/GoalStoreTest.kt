package org.ecangi.agent.iaaa.execution

import org.ecangi.agent.iaaa.execution.GoalStore.Status
import org.ecangi.agent.iaaa.execution.TaskMachine.State
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** GPT audit T7-007/005: a goal is its own record; its status follows its current plan and the clock. */
class GoalStoreTest {
    @get:Rule val tmp = TemporaryFolder()
    private fun task(id: String, state: State, version: Int = 1) =
        ExecutionStore.Task(id, "g", "o", state, emptyList(), goalId = "G", planVersion = version)
    private val goal = GoalStore.Goal("G", "Finance file", "offer signed", deadline = 1_000, version = 2)

    @Test fun aGoalSurvivesAReopen() {
        val store = GoalStore(File(tmp.root, "goals.json")) { 5 }
        store.save(goal.copy(reasons = listOf("v2: bank refused")))
        val again = GoalStore(File(tmp.root, "goals.json")).get("G")!!
        assertEquals("offer signed", again.criteria); assertEquals(2, again.version)
        assertEquals(listOf("v2: bank refused"), again.reasons); assertEquals(1_000L, again.deadline)
    }

    @Test fun statusFollowsTheCurrentPlanOnly() {
        assertEquals(Status.ACTIVE, GoalStore.status(goal, listOf(task("a", State.QUEUED, 2), task("old", State.CANCELLED, 1)), 10))
        assertEquals(Status.DONE, GoalStore.status(goal, listOf(task("a", State.COMPLETED, 2), task("old", State.CANCELLED, 1)), 10))
        assertEquals(Status.STOPPED, GoalStore.status(goal, listOf(task("a", State.FAILED, 2)), 10))
        assertEquals(Status.OVERDUE, GoalStore.status(goal, listOf(task("a", State.QUEUED, 2)), 2_000))
        assertEquals(Status.ACTIVE, GoalStore.status(goal, emptyList(), 2_000))   // no task of this plan yet: unchanged
    }
}
