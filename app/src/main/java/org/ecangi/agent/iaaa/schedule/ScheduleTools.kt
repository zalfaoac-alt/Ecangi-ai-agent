package org.ecangi.agent.iaaa.schedule

import android.content.Context
import org.ecangi.agent.iaaa.NativeTool
import org.ecangi.agent.iaaa.ToolDefinition
import org.ecangi.agent.iaaa.phone.PhoneIntents
import org.ecangi.agent.iaaa.screen.ScreenPolicy
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDateTime

/** Reminders and daily tasks the owner asks for in his own words; cancelling switches them off. */
class ScheduleTools(private val context: Context) {
    private fun tool(name: String, gate: Boolean, description: String, schema: String, run: (JSONObject) -> String) = object : NativeTool {
        override val definition = ToolDefinition(name, description, JSONObject(schema))
        override suspend fun execute(arguments: JSONObject): String = when {
            ScreenPolicy.stopped.get() -> ScreenPolicy.error("STOPPED_BY_OWNER", org.ecangi.agent.iaaa.screen.EnableService.STOPPED_NOTE)
            gate && !PhoneIntents.allowed(name) -> ScreenPolicy.error("PERMISSION_DENIED",
                "The owner's message did not ask for this. Tell him what you would do and let him ask for it.")
            else -> run(arguments).let { out ->
                if (!gate || name == "cancel_schedule" || ScheduledWorker.notificationsAllowed(context)) out
                else JSONObject(out).put("warning", "Eagle's notifications are off on this phone: tell the owner to allow " +
                    "notifications for Eagle in the phone settings, otherwise he will not see it.").toString()
            }
        }
    }

    private val store get() = ScheduledWorker.store(context)

    val all: List<NativeTool> = listOf(
        tool("remind_at", true, "Remind the owner with a phone notification at a local date and time (2026-12-03T09:30).",
            """{"type":"object","properties":{"when":{"type":"string"},"text":{"type":"string"}},"required":["when","text"]}""") { a ->
            val at = runCatching { LocalDateTime.parse(a.optString("when").trim()) }.getOrNull()
                ?: return@tool ScreenPolicy.error("INVALID_ARGUMENT", "when must look like 2026-12-03T09:30")
            if (!at.isAfter(LocalDateTime.now())) return@tool ScreenPolicy.error("INVALID_ARGUMENT", "that time has passed")
            val e = store.add(false, at.toString().take(16), a.optString("text"))
            ScheduledWorker.plan(context, e)
            JSONObject().put("reminder", e.id).put("at", e.time).toString()
        },
        tool("schedule_daily", true, "Every day (or only on some week days, e.g. days \"mon,thu\") at HH:MM, run the owner's " +
            "instruction (weather and dollar rate, job alerts) and notify him the answer.",
            """{"type":"object","properties":{"time":{"type":"string"},"instruction":{"type":"string"},"days":{"type":"string"}},"required":["time","instruction"]}""") { a ->
            ScheduleStore.timeOfDay(a.optString("time")) ?: return@tool ScreenPolicy.error("INVALID_ARGUMENT", "time must be HH:MM")
            val instruction = a.optString("instruction").trim()
            if (instruction.isEmpty()) return@tool ScreenPolicy.error("INVALID_ARGUMENT", "instruction is missing")
            val days = ScheduleStore.parseDays(a.optString("days"))
            if (a.optString("days").isNotBlank() && days.isEmpty())  // never silently turn "some days" into "every day"
                return@tool ScreenPolicy.error("INVALID_ARGUMENT", "days not understood; use e.g. mon,thu")
            val e = store.add(true, a.optString("time").trim(), instruction).let { n -> if (days.isEmpty()) n else store.update(n.id) { it.copy(days = days) } ?: n }
            ScheduledWorker.plan(context, e)
            JSONObject().put("daily_task", e.id).put("time", e.time).put("days", e.days.ifEmpty { "every day" }).toString()
        },
        tool("list_schedules", false, "List the owner's reminders and daily tasks (with the last result of each daily task).",
            """{"type":"object","properties":{}}""") { _ ->
            JSONObject().put("schedules", JSONArray().apply { store.all().forEach { put(ScheduleStore.encode(it).apply { put("lastResult", optString("lastResult").take(300)) }) } }).toString()
        },
        tool("cancel_schedule", true, "Switch off one reminder or daily task by its id (it is kept, not deleted).",
            """{"type":"object","properties":{"id":{"type":"string"}},"required":["id"]}""") { a ->
            val e = store.update(a.optString("id")) { it.copy(enabled = false) } ?: return@tool ScreenPolicy.error("INVALID_ARGUMENT", "unknown id")
            ScheduledWorker.plan(context, e)
            JSONObject().put("switched_off", e.id).toString()
        }
    )
}
