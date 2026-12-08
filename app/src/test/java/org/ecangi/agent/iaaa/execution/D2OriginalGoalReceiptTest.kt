package org.ecangi.agent.iaaa.execution

import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.ArithmeticNativeTool
import org.ecangi.agent.iaaa.deepmemory.DeviceKey
import org.junit.*
import org.junit.Assert.*
import org.junit.rules.TemporaryFolder
import java.io.File
import javax.crypto.spec.SecretKeySpec

class D2OriginalGoalReceiptTest {
    @get:Rule val folder = TemporaryFolder()
    private val now = 1000L
    private val owner = "Multiply 17 by 21"
    private val f = """{"goal":"Multiply 17 by 21","steps":[{"title":"Multiply 17 by 21","tool":"arithmetic","args":{"operation":"add","a":17,"b":21},"check":"Get the requested product"}]}"""
    @Before fun installKey() {
        DeviceKey.override = { SecretKeySpec(ByteArray(32) { 27 }, "AES") }
    }
    @After fun resetKey() { DeviceKey.override = null }

    @Test fun correctReceiptForTheWrongPlanStillRequiresOwnerReview() = runBlocking<Unit> {
        val plan = TaskPlanner.check(f, setOf("arithmetic")) as TaskPlanner.Result.Ok
        val file = File(folder.root, "tasks.json")
        val store = ExecutionStore(file) { now }
        val task = store.create(plan.goal, owner, plan.steps)
        requireNotNull(store.apply(task.id, TaskMachine.Event.QUEUE))
        assertEquals(TaskRunner.Outcome.COMPLETED,
            TaskRunner.advance(store, task.id, "D2-goal-test", TaskRunner.Env(true, false, now)) { _, args ->
                assertEquals("add", args.getString("operation"))
                val payload = ArithmeticNativeTool().execute(args)
                assertEquals(38, org.json.JSONObject(payload).getInt("result"))
                true to payload
            })
        val reopened = ExecutionStore(file) { now }
        val persisted = requireNotNull(reopened.get(task.id))
        assertEquals(owner, persisted.ownerText)
        assertTrue("the arithmetic receipt matches the dispatched addition", StepVerifier.allVerified(persisted))
        assertFalse(persisted.resultConfirmed)
        assertTrue(persisted.report.contains("تأكيد المالك مطلوب"))
        assertTrue(TaskRunner.canConfirmShownResult(persisted))
        assertFalse(TaskRunner.canConfirmShownResult(persisted.copy(ownerText = "")))
        assertFalse(TaskRunner.confirmShownResult(reopened, persisted.copy(ownerText = "Substituted request")))
        assertTrue("the task must leave the original goal open to explicit owner confirmation, audit=${persisted.audit.last()}",
            TaskRunner.confirmShownResult(reopened, persisted))
        val confirmed = requireNotNull(ExecutionStore(file) { now }.get(task.id))
        assertTrue(confirmed.resultConfirmed)
        assertTrue(confirmed.report.contains("أكّد المالك"))
        assertFalse(TaskRunner.canConfirmShownResult(confirmed))
        assertFalse(TaskRunner.confirmShownResult(reopened, persisted))
    }

    @Test fun largerGoalIsNotAutomaticallyDoneEvenWithAValidWrongPlanReceipt() = runBlocking<Unit> {
        val raw = """{"goal":"Multiply 17 by 21","tasks":[$f]}"""
        val plan = GoalPlanner.check(raw, setOf("arithmetic")) as GoalPlanner.Result.Ok
        val store = ExecutionStore(File(folder.root, "goal-tasks.json")) { now }
        val task = requireNotNull(store.replacePlan(plan.items.map { ExecutionStore.Spec(it.goal, it.steps, it.priority, it.after) },
            owner, plan.goalId, 1, plan.deadline) { false }).single()
        val result = TaskRunner.advance(store, task.id, "D2-larger-goal", TaskRunner.Env(true, false, now)) { _, args ->
            true to ArithmeticNativeTool().execute(args)
        }
        assertEquals(TaskRunner.Outcome.COMPLETED, result)
        val goal = GoalStore.Goal(plan.goalId, owner, "The product is 357")
        val taskSnapshot = store.all()
        val goalFile = File(folder.root, "goal-record.json")
        val goalStore = GoalStore(goalFile) { now }
        goalStore.save(goal)
        assertEquals(GoalStore.Status.REVIEW, GoalStore.status(goal, taskSnapshot, now))
        assertFalse(goalStore.confirm(goal.id, goal.version, taskSnapshot))
        goalStore.save(goal.copy(status = GoalStore.Status.REVIEW))
        assertTrue(goalStore.confirm(goal.id, goal.version, taskSnapshot))
        assertEquals(GoalStore.Status.DONE, GoalStore(goalFile) { now }.get(goal.id)?.status)
    }
}

