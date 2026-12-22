package org.ecangi.agent.iaaa.overnight

import org.ecangi.agent.iaaa.BackgroundTaskStore
import org.ecangi.agent.iaaa.spend.SpendMeter
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * The one-page morning brief: what the night did, task by task, in plain words. Pure. Findings shown are only the
 * verified sentences the task store kept (each quoted from a source that was read); nothing is summarised by a model
 * here, so the brief cannot claim more than was proven.
 *
 * Cost is an estimate, never presented as a bill: the meter prices DeepSeek's reported token counts at DeepSeek's
 * published rates. It covers every Eagle use of DeepSeek during the night, not only this work, and does not include
 * web search or another model provider. When any reply had no price data it is shown as unknown, never $0.
 */
object MorningBrief {
    private const val TITLE_CHARS = 70
    private const val FINDING_CHARS = 160
    private const val COST_SCOPE = " (estimate from token counts at DeepSeek's published prices; all Eagle use " +
        "of DeepSeek during the night; web search and other providers not included)"
    private val TIME = DateTimeFormatter.ofPattern("h:mm a", Locale.US)

    fun build(last: OvernightStore.Last, task: (String) -> BackgroundTaskStore.Task?, zone: ZoneId): String {
        val cost = last.spendMicros?.let { SpendMeter.usd(it) + COST_SCOPE }
            ?: "unknown (cost data or provider authorization unavailable)"
        val head = listOf(
            "Eagle overnight brief: ${time(last.startedAt, zone)} to ${time(last.endedAt, zone)}",
            "Night ended: ${reasonText(last.reason)}",
            "Steps run: ${last.steps}. Estimated DeepSeek cost: $cost",
        )
        val items = last.ids.mapIndexed { index, id -> "${index + 1}. " + item(task(id)) }
        return (head + items).joinToString("\n")
    }

    /** Pure: the owner-facing words for a reason code. */
    fun reasonText(code: String): String = when (code) {
        OvernightRunner.ALL_DONE -> "no more work it could do tonight."
        OvernightRunner.NOTHING_RUNNABLE -> "the remaining work could not be started."
        OvernightPolicy.WINDOW_CLOSED -> "the night window closed at ${OvernightPolicy.END_HOUR}:00 AM."
        OvernightPolicy.STEP_LIMIT -> "the safety limit of ${OvernightPolicy.MAX_STEPS_PER_NIGHT} steps a night."
        OvernightPolicy.BUDGET -> "your DeepSeek budget was reached."
        OvernightPolicy.STOPPED -> "you pressed Stop."
        OvernightPolicy.MODULE_OFF -> "overnight work was switched off."
        else -> code
    }

    private fun item(task: BackgroundTaskStore.Task?): String {
        if (task == null) return "Removed: no longer saved."
        val title = task.steps.firstOrNull()?.instruction.orEmpty().take(TITLE_CHARS)
        val done = task.steps.count { it.state == BackgroundTaskStore.StepState.COMPLETED }
        val found = task.steps.sumOf { it.citations.size }
        val dropped = task.steps.sumOf { it.discarded }
        val status = when (task.state) {
            BackgroundTaskStore.State.COMPLETED ->
                "Done: $title. $found verified findings with sources" +
                    if (dropped > 0) ", $dropped unsupported dropped." else "."
            BackgroundTaskStore.State.PAUSED ->
                "Stopped: $title. Step ${done + 1} of ${task.steps.size} failed (${task.errorCode ?: "unknown"}); " +
                    (if (OvernightAuthorization.needsReauthorization(task.errorCode))
                    "owner reauthorization needed. " else "not retried. ") + "$found verified so far."
            BackgroundTaskStore.State.CANCELLED -> "Cancelled: $title."
            else -> "Not finished: $title. $done of ${task.steps.size} steps done; continues next night."
        }
        val first = task.steps.flatMap { it.citations }.firstOrNull()?.text?.take(FINDING_CHARS)
        return if (first == null) status else "$status\n   - $first"
    }

    private fun time(millis: Long, zone: ZoneId): String = TIME.format(Instant.ofEpochMilli(millis).atZone(zone))
}
