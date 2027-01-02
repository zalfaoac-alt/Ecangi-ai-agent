package org.ecangi.agent.iaaa.execution

import org.ecangi.agent.iaaa.execution.GoalStore.Status
import org.ecangi.agent.iaaa.execution.TaskMachine.State
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** GPT audit T7-007/005: a goal is its own record; its status follows its current plan and the clock. */
class GoalStoreTest {
    @get:Rule val tmp = TemporaryFolder()
    private fun task(id: String, state: State, version: Int = 1) =
        ExecutionStore.Task(id, "g", "o", state, listOf(
            ExecutionStore.Step("s", "compute", "arithmetic", "{}", "result",
                if (state == State.COMPLETED) ExecutionStore.StepState.DONE else ExecutionStore.StepState.PENDING,
                verified = if (state == State.COMPLETED) true else null)), goalId = "G", planVersion = version)
    private val goal = GoalStore.Goal("G", "Finance file", "offer signed", deadline = 1_000, version = 2)

    @Test fun aGoalSurvivesAReopen() {
        val store = GoalStore(File(tmp.root, "goals.json")) { 5 }
        store.save(goal.copy(reasons = listOf("v2: bank refused")))
        val again = GoalStore(File(tmp.root, "goals.json")).get("G")!!
        assertEquals("offer signed", again.criteria); assertEquals(2, again.version)
        assertEquals(listOf("v2: bank refused"), again.reasons); assertEquals(1_000L, again.deadline)
    }

    @Test fun statusFollowsTheCurrentPlanOnly() {
        assertEquals(Status.ACTIVE, GoalStore.status(goal,
            listOf(task("a", State.QUEUED, 2), task("old", State.CANCELLED, 1)), 10))
        // Re-audit R-T7-03: finished and proven = REVIEW (he decides DONE); finished without proof stays ACTIVE.
        assertEquals(Status.REVIEW, GoalStore.status(goal,
            listOf(task("a", State.COMPLETED, 2), task("old", State.CANCELLED, 1)), 10))
        val unproven = task("a", State.COMPLETED, 2).copy(
            steps = listOf(ExecutionStore.Step("s", "t", "open_app", "{}", "c", ExecutionStore.StepState.EXECUTED)))
        assertEquals(Status.ACTIVE, GoalStore.status(goal, listOf(unproven), 10))
        assertEquals(Status.DONE, GoalStore.status(goal.copy(status = Status.DONE), listOf(task("a", State.QUEUED, 2)),
            10))
        assertEquals(Status.STOPPED, GoalStore.status(goal, listOf(task("a", State.FAILED, 2)), 10))
        assertEquals(Status.OVERDUE, GoalStore.status(goal, listOf(task("a", State.QUEUED, 2)), 2_000))
        assertEquals(Status.ACTIVE, GoalStore.status(goal, emptyList(), 2_000))   // no task of this plan yet: unchanged
    }

    @Test fun aCompletedMarkerWithoutAnyStepCannotMoveTheGoalIntoReview() {
        val missing = task("a", State.COMPLETED, 2).copy(steps = emptyList())
        assertEquals(Status.ACTIVE, GoalStore.status(goal, listOf(missing), 10))
    }

    /** Re-audit R-T7-02: a goal record lost or behind its tasks is rebuilt from them. */
    @Test fun aLostGoalRecordIsRebuilt() {
        val store = GoalStore(File(tmp.root, "g2.json"))
        store.save(goal.copy(version = 1))
        val fixed = store.repair(listOf(task("a", State.QUEUED, 2),
            task("x", State.QUEUED).copy(goal = "Other goal", goalId = "H")))
        assertEquals(setOf("G", "H"), fixed.map { it.id }.toSet())
        assertEquals(2, store.get("G")!!.version); assertEquals("Finance file", store.get("G")!!.text)
        assertEquals("Other goal", store.get("H")!!.text)
        assertTrue(store.repair(listOf(task("a", State.QUEUED, 2))).isEmpty())
    }

    /** PR #8 A-04/A-06 + review: rebuild uses the metadata saved with the tasks; an old version never overwrites a
     * newer one;
     *  confirming needs the current version in REVIEW; a REVIEW goal is listed once. */
    @Test fun recoveryAndConfirmationAreVersionSafe() {
        val store = GoalStore(File(tmp.root, "g3.json"))
        val meta = """{"text":"Finance file","criteria":"offer signed","reasons":["v2: bank refused"],"created":7}"""
        store.repair(listOf(task("a", State.COMPLETED, 2).copy(goalMetadata = meta)))
        val g = store.get("G")!!
        assertEquals("offer signed", g.criteria); assertEquals(7L, g.created);
            assertTrue(g.reasons.first() == "v2: bank refused")
        assertEquals(2, store.save(g.copy(version = 1, text = "stale")).version)
        assertEquals("Finance file", store.get("G")!!.text)
        store.save(g.copy(status = Status.REVIEW))
        assertEquals(1, store.all().count { it.id == "G" })
        assertFalse(store.confirm("G", 1, listOf(task("a", State.COMPLETED, 2))))
        assertFalse(store.confirm("G", 2, listOf(task("a", State.COMPLETED, 2), task("n", State.QUEUED, 3))))
        assertTrue(store.confirm("G", 2, listOf(task("a", State.COMPLETED, 2))))
        assertEquals(Status.DONE, store.get("G")!!.status)
    }
}
