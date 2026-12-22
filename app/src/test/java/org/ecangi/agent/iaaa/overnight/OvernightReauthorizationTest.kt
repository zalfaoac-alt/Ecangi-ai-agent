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


    @Test fun newPaidQueueIsNotCreatedUntilExactProviderBudgetAndStepsAreApproved() = runBlocking {
        val tasks = BackgroundTaskStore(temp.newFolder("new"))
        val plan = OvernightStore(File(temp.root, "new-plan.json"))
        val args = JSONObject().put("steps", org.json.JSONArray(listOf("research first", "verify second")))
        val denied = OvernightModule(tasks, plan, ZoneOffset.UTC, providerStatus = { meter }) {}
        assertFalse(JSONObject(denied.tools.first().execute(args)).getBoolean("success"))
        assertTrue(tasks.list().isEmpty())
        val allowed = OvernightModule(tasks, plan, ZoneOffset.UTC, providerStatus = { meter },
            approveReauthorization = { preview ->
                assertEquals(SpendMeter.DEEPSEEK, preview.getString("provider"))
                assertEquals(BUDGET, preview.getLong("monthly_budget_usd_micros"))
                assertEquals(args.getJSONArray("steps").toString(), preview.getJSONArray("steps").toString())
                true
            }) {}
        assertTrue(JSONObject(allowed.tools.first().execute(args)).getBoolean("success"))
        assertEquals(listOf("research first", "verify second"), tasks.list().single().steps.map { it.instruction })
        assertEquals(SpendMeter.DEEPSEEK, plan.snapshot().providers[tasks.list().single().id])
    }

    @Test fun longAcceptedPlanShowsEveryInstructionWithoutClippingAndDeniedPartQueuesNothing() = runBlocking {
        val tasks = BackgroundTaskStore(temp.newFolder("long"))
        val plan = OvernightStore(File(temp.root, "long-plan.json"))
        val steps = List(BackgroundTaskStore.MAX_STEPS) { "x".repeat(OvernightModule.MAX_STEP_CHARS) }
        val collected = Array(steps.size) { StringBuilder() }
        val consent = OvernightReauthorization(tasks, plan, { meter }, { part ->
            assertTrue(part.toString(2).length <= PREVIEW_LIMIT)
            assertEquals(SpendMeter.DEEPSEEK, part.getString("provider"))
            collected[part.getInt("step_number") - 1].append(part.getString("step_text"))
            true
        }) {}
        assertTrue(consent.authorizeNew(steps, SpendMeter.DEEPSEEK))
        assertEquals(steps, collected.map { it.toString() })
        var count = 0
        val denied = OvernightModule(tasks, plan, ZoneOffset.UTC, providerStatus = { meter },
            approveReauthorization = { ++count < 2 }) {}
        assertFalse(JSONObject(denied.tools.first().execute(JSONObject().put("steps", org.json.JSONArray(steps))))
            .getBoolean("success"))
        assertTrue(tasks.list().isEmpty())
        assertTrue(plan.snapshot().queue.isEmpty())
    }


    @Test fun disableAndReenableDuringApprovalCannotCommitStaleQueueOrRebind() = runBlocking {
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
        assertFalse(JSONObject(add.execute(JSONObject().put("steps", org.json.JSONArray(listOf("research")))))
            .getBoolean("success"))
        assertTrue(tasks.list().isEmpty())
        val legacy = tasks.create(listOf("old"))
        plan.enqueue(legacy.id)
        assertFalse(JSONObject(add.execute(JSONObject().put("resume_task_id", legacy.id))).getBoolean("success"))
        assertEquals(BackgroundTaskStore.State.CANCELLED, tasks.get(legacy.id)?.state)
        assertTrue(plan.snapshot().queue.isEmpty())
    }

    @Test fun stopAndQuickResumeDuringForegroundApprovalCancelsStaleCommit() = runBlocking {
        val tasks = BackgroundTaskStore(temp.newFolder("stop"))
        val plan = OvernightStore(File(temp.root, "stop-plan.json"))
        val module = OvernightModule(tasks, plan, ZoneOffset.UTC, providerStatus = { meter },
            approveReauthorization = {
                org.ecangi.agent.iaaa.screen.ScreenPolicy.stopAll(byOwner = true)
                org.ecangi.agent.iaaa.screen.ScreenPolicy.resume(byOwner = true)
                true
            }) {}
        val result = runCatching {
            org.ecangi.agent.iaaa.screen.ScreenPolicy.stoppable {
                module.tools.first().execute(JSONObject().put("steps", org.json.JSONArray(listOf("research"))))
            }
        }
        assertTrue(result.exceptionOrNull() is kotlinx.coroutines.CancellationException)
        assertTrue(tasks.list().isEmpty())
        assertTrue(plan.snapshot().queue.isEmpty())
    }

    private companion object {
        const val BUDGET = 1000L
        const val PREVIEW_LIMIT = 18_000
    }
}
