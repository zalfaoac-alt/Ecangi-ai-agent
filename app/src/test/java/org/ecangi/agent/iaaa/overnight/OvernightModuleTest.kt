package org.ecangi.agent.iaaa.overnight

import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.BackgroundTaskStore
import org.ecangi.agent.iaaa.deepmemory.DeviceKey
import org.ecangi.agent.iaaa.ToolPermission
import org.ecangi.agent.iaaa.governance.ActionGate
import org.ecangi.agent.iaaa.governance.ApprovalPolicy
import org.ecangi.agent.iaaa.spend.SpendMeter
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.ZoneOffset

class OvernightModuleTest {
    @get:Rule val temp = TemporaryFolder()

    private var wakes = 0
    private val tasks by lazy { BackgroundTaskStore(temp.newFolder("tasks")) }
    private val plan by lazy { OvernightStore(File(temp.root, "plan.json")) }
    private val module by lazy { OvernightModule(tasks, plan, ZoneOffset.UTC,
        providerStatus = { SpendMeter.Status(0, 0, false, APPROVED_BUDGET) },
        approveReauthorization = { true }) { wakes++ } }

    private fun call(name: String, arguments: JSONObject) =
        JSONObject(runBlocking { module.tools.single { it.definition.name == name }.execute(arguments) })

    private fun cancel(id: String) = call(OvernightModule.CANCEL, JSONObject().put("task_id", id))

    private fun add(vararg steps: Any) = call(OvernightModule.ADD, JSONObject().put("steps", JSONArray(steps.toList())))

    @Test fun fiveToolsAllClassifiedAndNoneAskingForSecretPermissions() {
        val names = module.tools.map { it.definition.name }
        assertEquals(listOf("overnight_add", "overnight_status", "overnight_cancel",
            "overnight_run_now_check", "overnight_run_now"), names)
        assertTrue(module.toolPermissions.values.all { it == ToolPermission.READ_ONLY })
        assertEquals(ActionGate.Category.DEVICE_REVERSIBLE, ActionGate.categoryOf("overnight_add"))
        assertEquals(ActionGate.Category.DEVICE_REVERSIBLE, ActionGate.categoryOf("overnight_cancel"))
        assertEquals(ActionGate.Category.PRIVATE_READ, ActionGate.categoryOf("overnight_status"))
        assertTrue(module.androidPermissions.isEmpty())
    }

    @Test fun aStopWhoseTaskListCannotBeOpenedNowStillEndsTonightsWork() {
        val key = javax.crypto.spec.SecretKeySpec(ByteArray(KEY_BYTES), "AES")
        try {
            DeviceKey.override = { key }
            val id = add("Find open grants").getString("task_id")
            DeviceKey.override = { null }
            runCatching { module.halt(OvernightPolicy.STOPPED) }
            DeviceKey.override = { key }
            assertEquals(BackgroundTaskStore.State.CANCELLED, tasks.get(id)?.state)
        } finally { DeviceKey.override = null }
    }

    @Test fun aPageOrDocumentCanNeverQueueNightWorkUnasked() {
        assertTrue(ApprovalPolicy.asksFirst("overnight_add", outsideContentSeen = true))
        assertFalse(ApprovalPolicy.asksFirst("overnight_add", outsideContentSeen = false))
    }

    @Test fun withNoBudgetSetNightWorkIsQueuedOnlyForAFreeServiceAndStopStillCancelsIt() {
        var previews = 0
        var free = false
        val open = OvernightModule(tasks, plan, ZoneOffset.UTC,
            providerStatus = { SpendMeter.Status(0, 0, false, null) }, freeReady = { free },
            approveReauthorization = { previews++; false }) { wakes++ }
        val steps = JSONObject().put("steps", JSONArray(listOf("Find open grants")))
        val refused = JSONObject(runBlocking {
            open.tools.single { it.definition.name == OvernightModule.ADD }.execute(steps) })
        assertFalse("no budget and no free service", refused.getBoolean("success"))
        assertEquals(0, wakes)
        free = true
        val reply = JSONObject(runBlocking {
            open.tools.single { it.definition.name == OvernightModule.ADD }
                .execute(steps)
        })
        assertTrue(reply.getBoolean("success"))
        assertEquals("no repeated foreground plan approval", 0, previews)
        val id = reply.getString("task_id")
        assertEquals(listOf(id), plan.snapshot().queue)
        open.stop()
        assertEquals(BackgroundTaskStore.State.CANCELLED, tasks.get(id)?.state)
        assertTrue(plan.snapshot().queue.isEmpty())
        assertEquals(1, wakes)
    }

    @Test fun addingQueuesTheTaskForTonightAndWakesTheNightRun() {
        val reply = add("Find open grants for rural agro-food businesses", "Check each deadline")
        assertTrue(reply.getBoolean("success"))
        val id = reply.getString("task_id")
        assertEquals(listOf(id), plan.snapshot().queue)
        assertEquals(2, tasks.get(id)?.steps?.size)
        assertEquals(BackgroundTaskStore.State.QUEUED, tasks.get(id)?.state)
        assertEquals(1, wakes)
    }

    @Test fun invalidRequestsQueueNothing() {
        val tooLong = "x".repeat(OvernightModule.MAX_STEP_CHARS + 1)
        val tooMany = JSONArray((0..BackgroundTaskStore.MAX_STEPS).map { "step $it" })
        listOf(add(), add(" "), add(7), add(tooLong), call(OvernightModule.ADD, JSONObject().put("steps", tooMany)),
            call(OvernightModule.ADD, JSONObject().put("steps", JSONArray().put("a")).put("send_to", "someone")),
            call(OvernightModule.ADD, JSONObject().put("steps", "a single string")))
            .forEach { assertEquals("INVALID_ARGUMENTS", it.getString("error_code")) }
        assertTrue(plan.snapshot().queue.isEmpty())
        assertTrue(tasks.list().isEmpty())
        assertEquals(0, wakes)
    }

    @Test fun statusShowsWhatWaitsAndTheLastBrief() {
        val id = add("Research one thing").getString("task_id")
        val status = call(OvernightModule.STATUS, JSONObject())
        val queued = status.getJSONArray("queued").getJSONObject(0)
        assertEquals(id, queued.getString("task_id"))
        assertEquals("QUEUED", queued.getString("state"))
        assertEquals(0, queued.getInt("done_steps"))
        assertFalse(status.getBoolean("night_in_progress"))
        assertEquals("", status.getString("last_brief"))
        plan.finish(OvernightStore.Last(listOf(id), OvernightRunner.ALL_DONE, 0L, 60_000L, 0, null), listOf(id))
        assertTrue(call(OvernightModule.STATUS, JSONObject()).getString("last_brief").contains("Not finished"))
    }

    @Test fun cancellingRemovesOnlyAWaitingTask() {
        val id = add("Research one thing").getString("task_id")
        assertEquals("UNKNOWN_TASK", cancel("nope").getString("error_code"))
        assertTrue(cancel(id).getBoolean("success"))
        assertTrue(plan.snapshot().queue.isEmpty())
        assertEquals(BackgroundTaskStore.State.CANCELLED, tasks.get(id)?.state)
        assertEquals("UNKNOWN_TASK", cancel(id).getString("error_code"))
    }

    @Test fun switchingOffAndStraightBackOnRevivesNothing() {
        var cancels = 0
        val switchable = OvernightModule(tasks, plan, ZoneOffset.UTC, cancelWork = { cancels++ }) { wakes++ }
        val id = add("Research one thing").getString("task_id")
        switchable.stop()
        switchable.start()
        assertEquals(1, cancels)
        assertEquals(BackgroundTaskStore.State.CANCELLED, tasks.get(id)?.state)
        assertTrue(plan.snapshot().queue.isEmpty())
        val status = call(OvernightModule.STATUS, JSONObject())
        assertEquals(0, status.getJSONArray("queued").length())
        assertTrue(status.getString("last_brief").contains("Cancelled"))
    }

    @Test fun theOwnersStopCancelsTheWorkAndTheTasks() {
        var cancels = 0
        val stoppable = OvernightModule(tasks, plan, ZoneOffset.UTC, cancelWork = { cancels++ }) { wakes++ }
        val id = add("Research one thing").getString("task_id")
        stoppable.halt(OvernightPolicy.STOPPED)
        assertEquals(1, cancels)
        assertEquals(BackgroundTaskStore.State.CANCELLED, tasks.get(id)?.state)
        assertEquals(OvernightPolicy.STOPPED, plan.snapshot().last?.reason)
    }

    @Test fun aStopReadsNoSwitchAndAnIncompletelyPricedDayHasNoCost() {
        val priced = SpendMeter.Status(day = 40_000L, month = 90_000L, unknownToday = false, budget = 50_000L)
        val unpriced = priced.copy(unknownToday = true)
        var reads = 0
        val stop = OvernightModule.inputsOf(priced, stopped = true, readSwitch = false) { reads++; true }
        assertEquals(0, reads)
        assertFalse(stop.moduleEnabled)
        assertTrue(stop.stopped)
        assertEquals(40_000L, stop.spendMicros)
        assertTrue(OvernightModule.inputsOf(priced, stopped = false, readSwitch = true) { true }.moduleEnabled)
        assertFalse(OvernightModule.inputsOf(priced, stopped = false, readSwitch = true) { null }.moduleEnabled)
        assertFalse(OvernightModule.inputsOf(priced, stopped = false, readSwitch = true) { false }.moduleEnabled)
        val unknown = OvernightModule.inputsOf(unpriced, stopped = false, readSwitch = true) { true }
        assertNull("a reply today had no price data", unknown.spendMicros)
        assertTrue(stop.budgetReached)
        assertTrue(OvernightModule.inputsOf(priced.copy(budget = null), false, true) { true }.budgetReached)
    }

    @Test fun stepsAreTrimmedAndOnlyTheStepsFieldIsAccepted() {
        val padded = JSONObject().put("steps", JSONArray().put(" a ").put("b"))
        assertEquals(listOf("a", "b"), OvernightModule.stepsOf(padded))
        assertNull(OvernightModule.stepsOf(JSONObject()))
        assertNull(OvernightModule.stepsOf(JSONObject().put("steps", JSONArray().put("a")).put("extra", 1)))
    }

    /** His chosen main mind works under the same standing authorization; a later change of mind asks again. */
    @Test fun nightWorkFollowsTheMainMindHeChoseAndAnotherMindNeedsHimAgain() {
        var mind = "backup:a.example/m#11111111"
        var budget: Long? = 1_000
        val open = OvernightModule(tasks, plan, ZoneOffset.UTC,
            providerStatus = { SpendMeter.Status(0, 0, false, budget) }, mind = { mind }) { wakes++ }
        fun ask(name: String, arguments: JSONObject) =
            JSONObject(runBlocking { open.tools.single { it.definition.name == name }.execute(arguments) })
        val steps = JSONObject().put("steps", JSONArray(listOf("Find open grants")))
        val queued = ask(OvernightModule.ADD, steps)
        assertTrue(queued.getBoolean("success"))
        assertEquals(mind, plan.snapshot().providers[queued.getString("task_id")])
        fun waiting() = ask(OvernightModule.STATUS, JSONObject()).getJSONArray("queued").getJSONObject(0)
        assertFalse(waiting().getBoolean("reauthorization_required"))
        mind = "backup:b.example/m#22222222"
        assertTrue(waiting().getBoolean("reauthorization_required"))
        budget = 0
        assertFalse(ask(OvernightModule.ADD, steps).getBoolean("success"))
    }

    private companion object {
        const val APPROVED_BUDGET = 1000L
        const val KEY_BYTES = 32
    }
}
