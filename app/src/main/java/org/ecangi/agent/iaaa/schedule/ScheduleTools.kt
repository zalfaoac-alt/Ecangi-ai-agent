package org.ecangi.agent.iaaa.schedule

import android.content.Context
import org.ecangi.agent.iaaa.NativeTool
import org.ecangi.agent.iaaa.ToolDefinition
import org.ecangi.agent.iaaa.notice.Notices
import org.ecangi.agent.iaaa.phone.PhoneIntents
import org.ecangi.agent.iaaa.screen.EnableService
import org.ecangi.agent.iaaa.screen.ScreenPolicy
import org.json.JSONArray
import org.json.JSONObject
import java.time.ZonedDateTime

/** Reminders and daily tasks the owner asks for in his own words; cancelling switches them off. */
class ScheduleTools(private val context: Context) {
    private fun tool(
        name: String, gate: Boolean, description: String, schema: String, run: suspend (JSONObject) -> String
    ) = object : NativeTool {
        override val definition = ToolDefinition(name, description, JSONObject(schema))
        override suspend fun execute(arguments: JSONObject): String = when {
            ScreenPolicy.stopped.get() -> ScreenPolicy.error("STOPPED_BY_OWNER", EnableService.STOPPED_NOTE)
            gate && !PhoneIntents.allowed(name) -> ScreenPolicy.error("PERMISSION_DENIED",
                "The owner's message did not ask for this. Tell him what you would do and let him ask for it.")
            else -> addNotificationWarning(name, gate, run(arguments))
        }
    }

    private fun addNotificationWarning(name: String, gate: Boolean, output: String): String {
        val reason = if (!gate || name == "cancel_schedule") null else ScheduledWorker.notificationBlockReason(context)
        return if (reason == null) output else JSONObject(output).apply {
            put("notification_block_reason", reason)
            val warning = "Notifications cannot be shown: $reason. " +
                "Check Eagle's notification permission and reminder channel."
            put("warning", listOf(optString("warning"), warning).filter { it.isNotBlank() }.joinToString(" "))
        }.toString()
    }

    private fun matchesExplicitDuration(args: JSONObject, duration: Long): Boolean =
        !args.has("when") && when (val raw = args.opt("in_minutes")) {
            is Int -> raw.toLong() == duration
            is Long -> raw == duration
            else -> false
        }

    private companion object {
        const val LIST_RESULT_LIMIT = 300
    }

    private val store get() = ScheduledWorker.store(context)

    val all: List<NativeTool> = listOf(
        tool("remind_at", true, "Remind the owner with a phone notification. For a relative request (e.g. in 5 minutes), pass the requested positive integer in in_minutes, not a calculated when. The device computes the time. For an absolute request use when (e.g. 2026-12-03T09:30). Pass exactly one. Report the exact persisted minute from the receipt, never 'about' or an estimated minute. State registration and notification warnings. If registration failed do not create a duplicate. Notification delivery is not verified. " +
            "A reminder that repeats: give the first occasion and the rule in repeat; " +
            "it costs nothing, unlike schedule_daily. " +
            "To postpone or move a reminder that exists, pass its id from list_schedules with the new time, " +
            "never a second reminder. " +
            "When it is about one of his long tasks or project actions pass about, " +
            "so it does not ring once that is done.",
            """{"type":"object","properties":{"when":{"type":"string","description":"Absolute local date and minute"},"in_minutes":{"type":"integer","minimum":1,"description":"Minutes from the device clock; mutually exclusive with when"},"text":{"type":"string","description":"Needed unless id is given"},"repeat":{"type":"string","description":"RFC 5545 rule in local time, hourly at most: FREQ=DAILY, FREQ=WEEKLY;BYDAY=MO,TH, FREQ=MONTHLY;BYMONTHDAY=31, FREQ=YEARLY, FREQ=HOURLY;INTERVAL=8; may end with COUNT or UNTIL"},"id":{"type":"string","description":"An existing reminder to move"},"about":{"type":"string","description":"task:<id> or action:<id>"}},"oneOf":[{"required":["when"],"not":{"required":["in_minutes"]}},{"required":["in_minutes"],"not":{"required":["when"]}}]}""") { a ->
            val now = ZonedDateTime.now()
            val owner = kotlin.coroutines.coroutineContext[PhoneIntents.Owner]
            val duration = owner?.text?.let(ScheduleReceipt::explicitMinutes)
            if (duration != null && !matchesExplicitDuration(a, duration)) {
                return@tool ScreenPolicy.error("INVALID_ARGUMENT",
                    "The owner explicitly requested $duration minutes. Pass in_minutes=$duration; no reminder has been saved.")
            }
            val pin = kotlin.coroutines.coroutineContext[ScheduleReceipt.PinnedReminder]
            val requested = (if (pin == null) ScheduleReceipt.requestedReminder(a, now, owner?.startedAt ?: now)
                else ScheduleReceipt.requestedPinned(a, now, pin))
                ?: return@tool ScreenPolicy.error("INVALID_ARGUMENT", "Use exactly one future minute-aligned when or positive integer in_minutes. The time must be representable in the device timezone.")
            val text = (a.opt("text") as? String)?.trim().orEmpty()
            val s = store
            val more = ScheduleReceipt.More(a.optString("repeat").trim(), a.optString("about").trim(),
                a.optString("id").trim().ifEmpty { null })
            if (text.isEmpty() && more.move == null)
                return@tool ScreenPolicy.error("INVALID_ARGUMENT", "reminder text is missing")
            ReminderRequest.problem(more, requested.at, more.move?.let(s::get)) { ReminderLinks.known(context, it) }
                ?.let { return@tool ScreenPolicy.error("INVALID_ARGUMENT", it) }
            val kept = more.copy(repeat = Recurrence.normal(more.repeat).orEmpty())
            val commit: () -> JSONObject = {
                var registration: ScheduledWorker.AlarmRegistration? = null
                ScheduleReceipt.recordReminder(s, requested, text, kept) {
                registration = ScheduledWorker.plan(context, it)
                // Moved to another time: what is on the screen of a single one speaks of the old time.
                if (more.move != null && it.repeat.isEmpty())
                    Notices.withdraw(context, ReminderActions.key(it.id), ReminderActions.noticeId(it.id))
            }.apply {
                    registration?.let { put("alarm_registration", it.name.lowercase(java.util.Locale.ROOT)) }
                    val stored = s.get(optString("id"))
                    stored?.let {
                        put("registration_detail", it.registrationDetail)
                        put("notification_state_at_registration", it.notificationStateAtRegistration)
                    }
                    if (registration == ScheduledWorker.AlarmRegistration.INEXACT)
                        put("warning", "Exact alarm access is unavailable. The saved target minute is ${requested.at}; Android may deliver it late. Check Alarms & reminders special access.")
                }
            }
            (if (pin == null) commit() else pin.commit(commit)).toString()
        },
        tool("schedule_daily", true, "Every day (or only on some week days, e.g. days \"mon,thu\") at HH:MM, run the owner's " +
            "instruction (weather and dollar rate, job alerts) and notify him the answer. " +
            "For a plain reminder use remind_at with repeat.",
            """{"type":"object","properties":{"time":{"type":"string"},"instruction":{"type":"string"},"days":{"type":"string"}},"required":["time","instruction"]}""") { a ->
            val time = ScheduleStore.timeOfDay(a.optString("time"))?.takeIf { it.second == 0 && it.nano == 0 } ?: return@tool ScreenPolicy.error("INVALID_ARGUMENT", "time must be HH:MM")
            val instruction = (a.opt("instruction") as? String)?.trim().orEmpty()
            if (instruction.isEmpty()) return@tool ScreenPolicy.error("INVALID_ARGUMENT", "instruction is missing")
            val days = ScheduleReceipt.requestedDays(a) ?: return@tool ScreenPolicy.error("INVALID_ARGUMENT", "days not understood; use e.g. mon,thu")
            val s = store
            val e = s.add(true, time.toString(), instruction, days)
            ScheduleReceipt.persisted("schedule_daily", s, e) { ScheduledWorker.plan(context, it) }.toString()
        },
        tool("list_schedules", false, "List the owner's reminders and daily tasks, including registration, alarm reception, delivery path and last result. Blank evidence fields mean unknown. A notification post request is not proof the owner saw it.",
            """{"type":"object","properties":{}}""") { _ ->
            val rows = JSONArray(store.all().map { entry ->
                ScheduleStore.encode(entry).put("lastResult", entry.lastResult.take(LIST_RESULT_LIMIT))
            })
            JSONObject().put("schedules", rows).toString()
        },
        tool("cancel_schedule", true, "Switch off one reminder or daily task by its id (it is kept, not deleted).",
            """{"type":"object","properties":{"id":{"type":"string"}},"required":["id"]}""") { a ->
            val s = store
            val e = s.update(a.optString("id")) { it.copy(enabled = false, offer = "") } ?: return@tool ScreenPolicy.error("INVALID_ARGUMENT", "unknown id")
            // Also when it is on the screen now.
            Notices.withdraw(context, ReminderActions.key(e.id), ReminderActions.noticeId(e.id))
            ScheduleReceipt.persisted("cancel_schedule", s, e) { ScheduledWorker.plan(context, it) }.toString()
        }
    )
}
