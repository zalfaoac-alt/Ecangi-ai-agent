package org.ecangi.agent.iaaa.overnight

import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.BackgroundTaskStore
import org.ecangi.agent.iaaa.governance.ApprovalPolicy
import org.ecangi.agent.iaaa.spend.SpendMeter
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.Instant
import java.time.ZoneOffset

class OvernightManualTest {
    @get:Rule val temp = TemporaryFolder()

    private fun facts(
        battery: Int? = 80,
        charging: Boolean = false,
        connected: Boolean = true,
        queued: Int = 1
    ) = OvernightManual.Facts(battery, charging, wifi = false, connected = connected, spendMicros = 2_500_000L,
        peak = true, queued = queued)

    @Test fun aRunNeedsQueuedWorkANetworkAndEnoughBatteryUnlessPlugged() {
        assertNull(OvernightManual.refusal(facts()))
        assertEquals(OvernightManual.NOTHING_QUEUED, OvernightManual.refusal(facts(queued = 0)))
        assertEquals(OvernightManual.NO_NETWORK, OvernightManual.refusal(facts(connected = false)))
        assertEquals(OvernightPolicy.BATTERY_LOW, OvernightManual.refusal(facts(battery = 19)))
        assertNull(OvernightManual.refusal(facts(battery = 5, charging = true)))
        assertNull(OvernightManual.refusal(facts(battery = null)))
    }

    @Test fun theBatteryLimitIsTwentyPercentUnplugged() {
        assertTrue(OvernightManual.tooLow(19, false))
        assertFalse(OvernightManual.tooLow(20, false))
        assertFalse(OvernightManual.tooLow(1, true))
    }

    @Test fun theReportShowsBatteryNetworkCostAndLimits() {
        val json = JSONObject(OvernightManual.report(facts()))
        assertEquals(80, json.getInt("battery_percent"))
        assertEquals("mobile_data", json.getString("network"))
        assertEquals(2.5, json.getDouble("spent_today_usd"), 0.0)
        assertTrue(json.getBoolean("peak_price_hour"))
        assertEquals(OvernightPolicy.MANUAL_MAX_STEPS, json.getInt("max_steps"))
        assertFalse(json.has("cannot_start"))
        assertEquals("none", JSONObject(OvernightManual.report(facts(connected = false))).getString("network"))
        assertEquals(OvernightPolicy.BATTERY_LOW,
            JSONObject(OvernightManual.report(facts(battery = 3))).getString("cannot_start"))
        val wifi = facts().copy(wifi = true, spendMicros = null, battery = null)
        val unknown = JSONObject(OvernightManual.report(wifi))
        assertEquals("wifi", unknown.getString("network"))
        assertTrue(unknown.isNull("spent_today_usd"))
        assertTrue(unknown.isNull("battery_percent"))
    }

    private fun conditions(now: String, started: String? = null, steps: Int = 0, budget: Boolean = false,
                           stopped: Boolean = false) = OvernightPolicy.Conditions(
        Instant.parse(now), ZoneOffset.UTC, stopped, true, budget, started?.let(Instant::parse), steps, manual = true)

    @Test fun aManualRunIgnoresTheNightClockAndThePeakPriceWait() {
        assertEquals(OvernightPolicy.Decision.Run, OvernightPolicy.decide(conditions("2026-12-23T13:00:00Z")))
        assertEquals(OvernightPolicy.Decision.Run, OvernightPolicy.decide(conditions("2026-12-23T02:00:00Z")))
    }

    @Test fun aManualRunStillEndsOnStopBudgetStepCapAndItsOwnTimeLimit() {
        val now = "2026-12-23T13:00:00Z"
        assertEquals(OvernightPolicy.Decision.End(OvernightPolicy.STOPPED),
            OvernightPolicy.decide(conditions(now, stopped = true)))
        assertEquals(OvernightPolicy.Decision.End(OvernightPolicy.BUDGET),
            OvernightPolicy.decide(conditions(now, budget = true)))
        assertEquals(OvernightPolicy.Decision.End(OvernightPolicy.STEP_LIMIT),
            OvernightPolicy.decide(conditions(now, steps = OvernightPolicy.MANUAL_MAX_STEPS)))
        assertEquals(OvernightPolicy.Decision.End(OvernightPolicy.WINDOW_CLOSED),
            OvernightPolicy.decide(conditions("2026-12-23T15:00:00Z", started = "2026-12-23T13:00:00Z")))
        assertEquals(OvernightPolicy.Decision.Run,
            OvernightPolicy.decide(conditions("2026-12-23T14:59:00Z", started = "2026-12-23T13:00:00Z")))
    }

    @Test fun theClosingRunOfAManualSessionIsTwoHoursOut() {
        val now = Instant.parse("2026-12-23T13:00:00Z")
        assertEquals(Instant.parse("2026-12-23T15:00:00Z"), OvernightPolicy.closeAt(now, ZoneOffset.UTC, true))
        assertEquals(Instant.parse("2026-12-24T07:00:00Z"),
            OvernightPolicy.closeAt(Instant.parse("2026-12-24T03:00:00Z"), ZoneOffset.UTC, false))
    }

    @Test fun theRunToolAsksFirstAndTheCheckToolDoesNot() {
        assertTrue(ApprovalPolicy.asksFirst("overnight_run_now", outsideContentSeen = false))
        assertFalse(ApprovalPolicy.asksFirst("overnight_run_now_check", outsideContentSeen = false))
    }

    private var wakes = 0

    private fun module(facts: OvernightManual.Facts) = OvernightModule(
        BackgroundTaskStore(temp.newFolder()), OvernightStore(File(temp.root, "plan.json")), ZoneOffset.UTC,
        providerStatus = { SpendMeter.Status(0, 0, false, null) }, wake = {}, manualFacts = { facts },
        wakeNow = { wakes++ })

    private fun call(module: OvernightModule, name: String) = JSONObject(runBlocking {
        module.tools.single { it.definition.name == name }.execute(JSONObject())
    })

    @Test fun runningNowIsRefusedWhenNothingIsQueuedAndStartsOnlyWhenAllowed() {
        val empty = module(facts(queued = 0))
        assertEquals(OvernightManual.NOTHING_QUEUED, call(empty, OvernightManual.RUN).getString("error_code"))
        assertEquals(0, wakes)
        assertEquals(0, call(empty, OvernightManual.CHECK).getInt("queued_tasks"))
    }

    @Test fun anAllowedRunWakesTheWorkerOnce() {
        val result = call(module(facts()), OvernightManual.RUN)
        assertTrue(result.getBoolean("started"))
        assertEquals(1, wakes)
    }
}
