package org.ecangi.agent.iaaa.overnight

import org.ecangi.agent.iaaa.spend.SpendMeter
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/**
 * When overnight work may run. Pure: every input is given, nothing is read from the phone here.
 *
 * The night is 12:00 AM to [END_HOUR] in the phone's own zone. The phone adds two conditions itself (WorkManager):
 * plugged in, and on an unmetered network. Inside the night Eagle prefers DeepSeek's off-peak price: during a peak
 * hour it waits for the next off-peak hour, but only while that still leaves time to work before the night ends.
 * The owner's Stop and switching the module off end the night at once; his budget and a step limit end it too.
 *
 * Peak hours come from SpendMeter.isPeak, which follows DeepSeek's published schedule: Monday to Friday, 01:00-04:00
 * and 06:00-10:00 UTC, weekends off-peak (api-docs.deepseek.com/quick_start/pricing, checked 2026-12-21). Chinese
 * public holidays are off-peak there but not modelled here: on such a day Eagle may wait when it need not, but it
 * never treats a peak hour as off-peak.
 */
object OvernightPolicy {
    const val END_HOUR = 7
    const val MAX_STEPS_PER_NIGHT = 40
    /** The owner's "work now" run: a short, bounded session outside the night's conditions (see [OvernightManual]). */
    const val MANUAL_MINUTES = 120L
    const val MANUAL_MAX_STEPS = 10
    private const val PEAK_SLACK_MINUTES = 60L
    private const val HOURS_AHEAD = 24L

    const val STOPPED = "stopped_by_owner"
    const val MODULE_OFF = "overnight_switched_off"
    const val BUDGET = "budget_reached"
    const val STEP_LIMIT = "night_step_limit"
    const val WINDOW_CLOSED = "night_window_closed"
    const val BEFORE_WINDOW = "before_night_window"
    const val PEAK_PRICE = "waiting_for_off_peak_price"
    const val BATTERY_LOW = "battery_too_low"

    /** [nightStartedAt] is set once the night's first step began; the night then ends at that day's [END_HOUR]. */
    data class Conditions(
        val now: Instant,
        val zone: ZoneId,
        val stopped: Boolean,
        val moduleEnabled: Boolean,
        val budgetReached: Boolean,
        val nightStartedAt: Instant? = null,
        val stepsTonight: Int = 0,
        val providerId: String = SpendMeter.DEEPSEEK,
        val manual: Boolean = false,
    )

    data class Window(val start: Instant, val end: Instant)

    sealed class Decision {
        object Run : Decision()
        data class Wait(val until: Instant, val reason: String) : Decision()
        data class End(val reason: String) : Decision()
    }

    fun decide(c: Conditions): Decision {
        val window = windowOf(c)
        return when {
            c.stopped -> Decision.End(STOPPED)
            !c.moduleEnabled -> Decision.End(MODULE_OFF)
            c.now.isBefore(window.start) -> Decision.Wait(window.start, BEFORE_WINDOW)
            !c.now.isBefore(window.end) -> Decision.End(WINDOW_CLOSED)
            c.budgetReached -> Decision.End(BUDGET)
            c.stepsTonight >= stepLimit(c) -> Decision.End(STEP_LIMIT)
            else -> priced(c, window)
        }
    }

    private fun windowOf(c: Conditions): Window =
        if (c.manual) manualWindow(c)
        else c.nightStartedAt?.let { Window(it, endOf(it, c.zone)) } ?: nextWindow(c.now, c.zone)

    private fun stepLimit(c: Conditions) = if (c.manual) MANUAL_MAX_STEPS else MAX_STEPS_PER_NIGHT

    /** A manual run was chosen after the owner saw the cost, and another provider's pricing is not assumed. */
    private fun priced(c: Conditions, window: Window): Decision =
        if (c.manual || c.providerId != SpendMeter.DEEPSEEK) Decision.Run
        else peakWait(c.now, window.end) ?: Decision.Run

    /** A manual session lasts [MANUAL_MINUTES] from its first step; Stop, switch-off and budget still end it. */
    private fun manualWindow(c: Conditions): Window {
        val start = c.nightStartedAt ?: c.now
        return Window(start, start.plus(MANUAL_MINUTES, ChronoUnit.MINUTES))
    }

    /** When the closing run of a night that opens at [now] is due. */
    fun closeAt(now: Instant, zone: ZoneId, manual: Boolean): Instant =
        if (manual) now.plus(MANUAL_MINUTES, ChronoUnit.MINUTES) else endOf(now, zone)

    /** The night that contains [now], or the next one when [now] is after [END_HOUR]. */
    fun nextWindow(now: Instant, zone: ZoneId): Window {
        val local = now.atZone(zone)
        val day = if (local.hour < END_HOUR) local.toLocalDate() else local.toLocalDate().plusDays(1)
        return Window(day.atStartOfDay(zone).toInstant(), day.atTime(END_HOUR, 0).atZone(zone).toInstant())
    }

    /** The end of the night that started at [start]. */
    fun endOf(start: Instant, zone: ZoneId): Instant =
        start.atZone(zone).toLocalDate().atTime(END_HOUR, 0).atZone(zone).toInstant()

    /** The next night's start strictly after [now]: unfinished work continues then, never in a busy loop. */
    fun nextStartAfter(now: Instant, zone: ZoneId): Instant =
        now.atZone(zone).toLocalDate().plusDays(1).atStartOfDay(zone).toInstant()

    private fun peakWait(now: Instant, end: Instant): Decision? {
        if (!SpendMeter.isPeak(now)) return null
        val hour = now.truncatedTo(ChronoUnit.HOURS)
        val offPeak = (1..HOURS_AHEAD).asSequence().map { hour.plus(it, ChronoUnit.HOURS) }
            .firstOrNull { !SpendMeter.isPeak(it) }
        return offPeak?.takeIf { !it.plus(PEAK_SLACK_MINUTES, ChronoUnit.MINUTES).isAfter(end) }
            ?.let { Decision.Wait(it, PEAK_PRICE) }
    }
}
