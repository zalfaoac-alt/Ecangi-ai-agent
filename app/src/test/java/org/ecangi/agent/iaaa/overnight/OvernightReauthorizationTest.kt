package org.ecangi.agent.iaaa.overnight

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.ecangi.agent.iaaa.BackgroundTaskStore
import org.ecangi.agent.iaaa.NativeToolCall
import org.ecangi.agent.iaaa.ToolAuthorization
import org.ecangi.agent.iaaa.composio.ComposioRun
import org.ecangi.agent.iaaa.phone.PhoneIntents
import org.ecangi.agent.iaaa.spend.SpendMeter
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.ZoneOffset

class OvernightReauthorizationTest {
    @get:Rule val temp = TemporaryFolder()
    private val meter = SpendMeter.Status(0, 0, false, BUDGET)

    @Test fun oldPausedTaskRetainsProgressUntilOwnerApprovesExactPreview() = runBlocking {
        val tasks = BackgroundTaskStore(temp.newFolder("tasks"))
        val plan = OvernightStore(File(temp.root, "overnight.json"))
        val task = tasks.create(listOf("first", "second"))
        plan.enqueue(task.id)
        assertTrue(tasks.begin(task.id, "worker") != null)
        assertTrue(tasks.pause(task.id, "worker", OvernightAuthorization.REAUTHORIZE))
        var approved = false
        var wakes = 0
        val module = OvernightModule(tasks, plan, ZoneOffset.UTC, providerStatus = { meter },
            approveReauthorization = { preview ->
                assertEquals(task.id, preview.getString("resume_task_id"))
                assertEquals(SpendMeter.DEEPSEEK, preview.getString("provider"))
                assertEquals("first", preview.getJSONArray("steps").getString(0))
                assertEquals("second", preview.getJSONArray("steps").getString(1))
                assertEquals(SpendMeter.usd(BUDGET), preview.getString("monthly_budget_usd"))
                approved
            }) { wakes++ }
        val tool = module.tools.first { it.definition.name == OvernightModule.ADD }
        val args = JSONObject().put("resume_task_id", task.id)
        assertFalse(JSONObject(tool.execute(args)).getBoolean("success"))
        assertEquals(BackgroundTaskStore.State.PAUSED, tasks.get(task.id)?.state)
        assertTrue(plan.snapshot().providers.isEmpty())
        approved = true
        assertTrue(JSONObject(tool.execute(args)).getBoolean("success"))
        assertEquals(SpendMeter.DEEPSEEK, plan.snapshot().providers[task.id])
        assertEquals(BackgroundTaskStore.State.QUEUED, tasks.get(task.id)?.state)
        assertEquals(listOf("first", "second"), tasks.get(task.id)?.steps?.map { it.instruction })
        assertFalse(JSONObject(tool.execute(args)).getBoolean("success"))
        assertEquals(1, wakes)
    }

    @Test fun actualForegroundApprovalFailsClosedWithoutAttendedContextAndChecksExactPayload() = runBlocking {
        val args = JSONObject().put("resume_task_id", "task").put("provider", SpendMeter.DEEPSEEK)
        assertFalse(OvernightReauthorization.foregroundApproval(args))
        var seen = 0
        val consent = ComposioRun(object : ToolAuthorization {
            override suspend fun approved(call: NativeToolCall, arguments: JSONObject): Boolean {
                seen++
                assertEquals(OvernightModule.ADD, call.name)
                assertEquals(arguments.toString(), call.arguments)
                return true
            }
        })
        withContext(consent) { assertFalse(OvernightReauthorization.foregroundApproval(args)) }
        withContext(consent + PhoneIntents.Owner("Resume the overnight task")) {
            assertTrue(OvernightReauthorization.foregroundApproval(args))
        }
        assertEquals(1, seen)
    }


    @Test fun newQueueRunsUnderStandingAuthorizationWithoutForegroundApprovalAndHonoursASetBudget() = runBlocking {
        val tasks = BackgroundTaskStore(temp.newFolder("new"))
        val plan = OvernightStore(File(temp.root, "new-plan.json"))
        val args = JSONObject().put("steps", org.json.JSONArray(listOf("research first", "verify second")))
        var status: SpendMeter.Status? = meter.copy(budget = BUDGET * 9, month = BUDGET * 5)
        var prompts = 0
        val module = OvernightModule(tasks, plan, ZoneOffset.UTC, providerStatus = { status },
            approveReauthorization = { prompts++; false }) {}
        val add = module.tools.first { it.definition.name == OvernightModule.ADD }
        assertTrue("inside his budget", JSONObject(add.execute(args)).getBoolean("success"))
        assertEquals(0, prompts)
        assertEquals(listOf("research first", "verify second"), tasks.list().single().steps.map { it.instruction })
        assertEquals(SpendMeter.DEEPSEEK, plan.snapshot().providers[tasks.list().single().id])
        for (blocked in listOf(meter.copy(month = BUDGET), meter.copy(budget = null), meter.copy(unknownToday = true), null)) {
            status = blocked
            val refusal = JSONObject(add.execute(args))
            assertFalse(refusal.getBoolean("success"))
            assertEquals(OvernightAuthorization.UNKNOWN_BUDGET, refusal.getString("error_code"))
            assertEquals(1, tasks.list().size)
        }
        status = meter
        assertTrue(JSONObject(add.execute(args)).getBoolean("success"))
        assertEquals(2, tasks.list().size)
        assertEquals(0, prompts)
    }

    @Test fun longResumedPlanShowsEveryInstructionWithoutClippingAndDeniedPartRebindsNothing() = runBlocking {
        val tasks = BackgroundTaskStore(temp.newFolder("long"))
        val plan = OvernightStore(File(temp.root, "long-plan.json"))
        val steps = List(BackgroundTaskStore.MAX_STEPS) { "x".repeat(OvernightModule.MAX_STEP_CHARS) }
        val task = pausedForReauthorization(tasks, plan, steps)
        val args = JSONObject().put("resume_task_id", task.id)
        var count = 0
        val denied = OvernightModule(tasks, plan, ZoneOffset.UTC, providerStatus = { meter },
            approveReauthorization = { ++count < 2 }) {}
        assertFalse(JSONObject(denied.tools.first().execute(args)).getBoolean("success"))
        assertEquals(BackgroundTaskStore.State.PAUSED, tasks.get(task.id)?.state)
        assertTrue(plan.snapshot().providers.isEmpty())
        val collected = Array(steps.size) { StringBuilder() }
        val allowed = OvernightModule(tasks, plan, ZoneOffset.UTC, providerStatus = { meter },
            approveReauthorization = { part ->
                assertTrue(part.toString(2).length <= PREVIEW_LIMIT)
                assertEquals(SpendMeter.DEEPSEEK, part.getString("provider"))
                collected[part.getInt("step_number") - 1].append(part.getString("step_text"))
                true
            }) {}
        assertTrue(JSONObject(allowed.tools.first().execute(args)).getBoolean("success"))
        assertEquals(steps, collected.map { it.toString() })
        assertEquals(SpendMeter.DEEPSEEK, plan.snapshot().providers[task.id])
    }

    @Test fun resumeWithoutASetBudgetSaysSoAndStillNeedsTheOwnersExplicitApproval() = runBlocking {
        val tasks = BackgroundTaskStore(temp.newFolder("nocap"))
        val plan = OvernightStore(File(temp.root, "nocap-plan.json"))
        val task = pausedForReauthorization(tasks, plan, listOf("first"))
        var shown: JSONObject? = null
        val module = OvernightModule(tasks, plan, ZoneOffset.UTC, providerStatus = { meter.copy(budget = null) },
            freeReady = { true }, approveReauthorization = { shown = it; false }) {}
        assertFalse(JSONObject(module.tools.first().execute(JSONObject().put("resume_task_id", task.id)))
            .getBoolean("success"))
        val preview = requireNotNull(shown)
        assertTrue(preview.isNull("monthly_budget_usd_micros"))
        assertTrue(preview.getString("monthly_budget_usd").startsWith("none set"))
        assertEquals(BackgroundTaskStore.State.PAUSED, tasks.get(task.id)?.state)
        assertTrue(plan.snapshot().providers.isEmpty())
    }

    @Test fun resumeUnderASetBudgetWithUnknownSpendIsRefusedWithoutAskingAndStaysPaused() = runBlocking {
        val tasks = BackgroundTaskStore(temp.newFolder("unknown"))
        val plan = OvernightStore(File(temp.root, "unknown-plan.json"))
        val task = pausedForReauthorization(tasks, plan, listOf("first"))
        var asked = 0
        val module = OvernightModule(tasks, plan, ZoneOffset.UTC,
            providerStatus = { meter.copy(unknownMonth = true) },
            approveReauthorization = { asked++; true }) {}
        val reply = JSONObject(module.tools.first().execute(JSONObject().put("resume_task_id", task.id)))
        assertFalse(reply.getBoolean("success"))
        assertEquals(OvernightAuthorization.UNKNOWN_BUDGET, reply.getString("error_code"))
        assertEquals(0, asked)
        assertEquals(BackgroundTaskStore.State.PAUSED, tasks.get(task.id)?.state)
        assertTrue(plan.snapshot().providers.isEmpty())
    }

    @Test fun disableAndReenableDuringApprovalCannotRebindAStaleTask() = runBlocking {
        val tasks = BackgroundTaskStore(temp.newFolder("revoked"))
        val plan = OvernightStore(File(temp.root, "revoked-plan.json"))
        lateinit var module: OvernightModule
        module = OvernightModule(tasks, plan, ZoneOffset.UTC, providerStatus = { meter },
            approveReauthorization = {
                module.stop()
                module.start()
                true
            }) {}
        val add = module.tools.first()
        val legacy = tasks.create(listOf("old"))
        plan.enqueue(legacy.id)
        assertFalse(JSONObject(add.execute(JSONObject().put("resume_task_id", legacy.id))).getBoolean("success"))
        assertEquals(BackgroundTaskStore.State.CANCELLED, tasks.get(legacy.id)?.state)
        assertTrue(plan.snapshot().queue.isEmpty())
        val paused = pausedForReauthorization(tasks, plan, listOf("research"))
        assertFalse(JSONObject(add.execute(JSONObject().put("resume_task_id", paused.id))).getBoolean("success"))
        assertEquals(BackgroundTaskStore.State.CANCELLED, tasks.get(paused.id)?.state)
        assertTrue(plan.snapshot().queue.isEmpty())
        assertTrue(plan.snapshot().providers.isEmpty())
    }

    @Test fun stopAndQuickResumeDuringForegroundApprovalCancelsStaleCommit() = runBlocking {
        val tasks = BackgroundTaskStore(temp.newFolder("stop"))
        val plan = OvernightStore(File(temp.root, "stop-plan.json"))
        val task = pausedForReauthorization(tasks, plan, listOf("research"))
        val module = OvernightModule(tasks, plan, ZoneOffset.UTC, providerStatus = { meter },
            approveReauthorization = {
                org.ecangi.agent.iaaa.screen.ScreenPolicy.stopAll(byOwner = true)
                org.ecangi.agent.iaaa.screen.ScreenPolicy.resume(byOwner = true)
                true
            }) {}
        val result = runCatching {
            org.ecangi.agent.iaaa.screen.ScreenPolicy.stoppable {
                module.tools.first().execute(JSONObject().put("resume_task_id", task.id))
            }
        }
        assertTrue(result.exceptionOrNull() is kotlinx.coroutines.CancellationException)
        assertTrue(plan.snapshot().providers.isEmpty())
        assertEquals(BackgroundTaskStore.State.PAUSED, tasks.get(task.id)?.state)
    }

    private fun pausedForReauthorization(tasks: BackgroundTaskStore, plan: OvernightStore, steps: List<String>):
        BackgroundTaskStore.Task {
        val task = tasks.create(steps)
        plan.enqueue(task.id)
        assertTrue(tasks.begin(task.id, "worker") != null)
        assertTrue(tasks.pause(task.id, "worker", OvernightAuthorization.REAUTHORIZE))
        return requireNotNull(tasks.get(task.id))
    }

    private companion object {
        const val BUDGET = 1000L
        const val PREVIEW_LIMIT = 18_000
    }
}
