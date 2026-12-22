package org.ecangi.agent.iaaa.overnight

import org.ecangi.agent.iaaa.overnight.OvernightPolicy.Decision
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset

class OvernightPolicyTest {
    private val beirut = ZoneId.of("Asia/Beirut")
    private val opened = Instant.parse("2026-12-20T00:05:00Z")

    private fun at(text: String) = Instant.parse(text)

    /** Defaults: inside the owner's switches on, no budget reached, no night open; [change] adjusts one case. */
    private fun decide(
        now: String,
        zone: ZoneId = ZoneOffset.UTC,
        change: (OvernightPolicy.Conditions) -> OvernightPolicy.Conditions = { it },
    ) = OvernightPolicy.decide(change(OvernightPolicy.Conditions(at(now), zone, false, true, false)))

    @Test fun beforeTheNightItWaitsForMidnightInThePhonesZone() {
        // 8:00 PM in Beirut on Monday: tonight starts at 12:00 AM Beirut = 22:00 UTC.
        assertEquals(Decision.Wait(at("2026-12-21T22:00:00Z"), OvernightPolicy.BEFORE_WINDOW),
            decide("2026-12-21T18:00:00Z", zone = beirut))
    }

    @Test fun anotherProviderIsNeverAssumedPricedSoItRunsOnlyAfterTheAuthorizationCheck() {
        assertEquals(Decision.Run, decide("2026-12-20T02:00:00Z") { it.copy(providerId = "other") })
        assertEquals(Decision.End(OvernightPolicy.STOPPED),
            decide("2026-12-20T02:00:00Z") { it.copy(providerId = "other", stopped = true) })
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
        assertEquals(Decision.Run, decide("2026-12-20T06:59:00Z") { it.copy(nightStartedAt = opened) })
        assertEquals(Decision.End(OvernightPolicy.WINDOW_CLOSED),
            decide("2026-12-20T07:00:00Z") { it.copy(nightStartedAt = opened) })
        assertEquals(Decision.End(OvernightPolicy.WINDOW_CLOSED),
            decide("2026-12-21T03:00:00Z") { it.copy(nightStartedAt = opened) })
    }

    @Test fun stopAndSwitchingOffEndTheNightEvenBeforeItStarts() {
        assertEquals(Decision.End(OvernightPolicy.STOPPED), decide("2026-12-20T12:00:00Z") { it.copy(stopped = true) })
        assertEquals(Decision.End(OvernightPolicy.MODULE_OFF),
            decide("2026-12-20T02:00:00Z") { it.copy(moduleEnabled = false) })
    }

    @Test fun theBudgetIsCheckedWhenTheNightComesNotBefore() {
        assertEquals(Decision.Wait(at("2026-12-21T00:00:00Z"), OvernightPolicy.BEFORE_WINDOW),
            decide("2026-12-20T12:00:00Z") { it.copy(budgetReached = true) })
        assertEquals(Decision.End(OvernightPolicy.BUDGET),
            decide("2026-12-20T02:00:00Z") { it.copy(budgetReached = true) })
    }

    @Test fun aNightNeverRunsMoreThanTheStepLimit() {
        val limit = OvernightPolicy.MAX_STEPS_PER_NIGHT
        assertEquals(Decision.Run,
            decide("2026-12-20T02:00:00Z") { it.copy(nightStartedAt = opened, stepsTonight = limit - 1) })
        assertEquals(Decision.End(OvernightPolicy.STEP_LIMIT),
            decide("2026-12-20T02:00:00Z") { it.copy(nightStartedAt = opened, stepsTonight = limit) })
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
