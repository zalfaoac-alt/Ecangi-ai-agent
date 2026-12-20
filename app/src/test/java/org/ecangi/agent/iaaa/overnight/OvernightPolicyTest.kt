package org.ecangi.agent.iaaa.overnight

import org.ecangi.agent.iaaa.overnight.OvernightPolicy.Decision
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset

class OvernightPolicyTest {
    private val beirut = ZoneId.of("Asia/Beirut")

    private fun at(text: String) = Instant.parse(text)

    private fun decide(
        now: String,
        zone: ZoneId = ZoneOffset.UTC,
        stopped: Boolean = false,
        enabled: Boolean = true,
        budget: Boolean = false,
        started: String? = null,
        steps: Int = 0,
    ) = OvernightPolicy.decide(
        OvernightPolicy.Conditions(at(now), zone, stopped, enabled, budget, started?.let { at(it) }, steps),
    )

    @Test fun beforeTheNightItWaitsForMidnightInThePhonesZone() {
        // 8:00 PM in Beirut on Monday: tonight starts at 12:00 AM Beirut = 22:00 UTC.
        assertEquals(Decision.Wait(at("2026-12-21T22:00:00Z"), OvernightPolicy.BEFORE_WINDOW),
            decide("2026-12-21T18:00:00Z", zone = beirut))
    }

    @Test fun insideTheNightAtAnOffPeakHourItRuns() {
        assertEquals(Decision.Run, decide("2026-12-20T02:00:00Z"))
    }

    @Test fun atAPeakHourItWaitsForTheNextOffPeakHourWhenTimeRemains() {
        // Monday 01:30 UTC is DeepSeek peak; 04:00 UTC is off-peak and leaves an hour before 07:00.
        assertEquals(Decision.Wait(at("2026-12-21T04:00:00Z"), OvernightPolicy.PEAK_PRICE),
            decide("2026-12-21T01:30:00Z"))
    }

    @Test fun atAPeakHourItRunsAnywayWhenNoOffPeakTimeIsLeftTonight() {
        assertEquals(Decision.Run, decide("2026-12-21T06:30:00Z"))
    }

    @Test fun anOpenNightEndsAtItsClosingHour() {
        assertEquals(Decision.Run, decide("2026-12-20T06:59:00Z", started = "2026-12-20T00:05:00Z"))
        assertEquals(Decision.End(OvernightPolicy.WINDOW_CLOSED),
            decide("2026-12-20T07:00:00Z", started = "2026-12-20T00:05:00Z"))
        assertEquals(Decision.End(OvernightPolicy.WINDOW_CLOSED),
            decide("2026-12-21T03:00:00Z", started = "2026-12-20T00:05:00Z"))
    }

    @Test fun stopAndSwitchingOffEndTheNightEvenBeforeItStarts() {
        assertEquals(Decision.End(OvernightPolicy.STOPPED), decide("2026-12-20T12:00:00Z", stopped = true))
        assertEquals(Decision.End(OvernightPolicy.MODULE_OFF), decide("2026-12-20T02:00:00Z", enabled = false))
    }

    @Test fun theBudgetIsCheckedWhenTheNightComesNotBefore() {
        assertEquals(Decision.Wait(at("2026-12-21T00:00:00Z"), OvernightPolicy.BEFORE_WINDOW),
            decide("2026-12-20T12:00:00Z", budget = true))
        assertEquals(Decision.End(OvernightPolicy.BUDGET), decide("2026-12-20T02:00:00Z", budget = true))
    }

    @Test fun aNightNeverRunsMoreThanTheStepLimit() {
        val started = "2026-12-20T00:05:00Z"
        val limit = OvernightPolicy.MAX_STEPS_PER_NIGHT
        assertEquals(Decision.Run, decide("2026-12-20T02:00:00Z", started = started, steps = limit - 1))
        assertEquals(Decision.End(OvernightPolicy.STEP_LIMIT),
            decide("2026-12-20T02:00:00Z", started = started, steps = limit))
    }

    @Test fun unfinishedWorkResumesAtTheNextNightNotAtOnce() {
        val utc = ZoneOffset.UTC
        assertEquals(at("2026-12-21T00:00:00Z"), OvernightPolicy.nextStartAfter(at("2026-12-20T07:00:00Z"), utc))
        assertEquals(at("2026-12-21T00:00:00Z"), OvernightPolicy.nextStartAfter(at("2026-12-20T00:00:00Z"), utc))
        assertEquals(at("2026-12-20T07:00:00Z"), OvernightPolicy.endOf(at("2026-12-20T00:05:00Z"), ZoneOffset.UTC))
    }

    @Test fun theWindowFollowsTheZoneTheNightIsIn() {
        val window = OvernightPolicy.nextWindow(at("2026-12-20T23:30:00Z"), beirut)
        assertEquals(at("2026-12-20T22:00:00Z"), window.start)
        assertEquals(at("2026-12-21T05:00:00Z"), window.end)
    }
}
