package org.ecangi.agent.iaaa.schedule

import java.time.LocalDateTime

/** Pure: why a reminder cannot be kept as asked, in words the assistant can act on; null when it can. */
internal object ReminderRequest {
    private const val NOT_SAVED = "; no reminder has been saved."

    fun problem(
        more: ScheduleReceipt.More, at: LocalDateTime, existing: ScheduleStore.Entry?, known: (String) -> Boolean
    ): String? = if (more.move != null) moving(more, existing) else setting(more, at, known)

    private fun moving(more: ScheduleReceipt.More, existing: ScheduleStore.Entry?): String? = when {
        more.repeat.isNotEmpty() || more.about.isNotEmpty() ->
            "id only moves a reminder. To change its rule cancel it and set a new one."
        existing == null -> "There is no reminder with this id; see list_schedules."
        existing.daily -> "This id is a daily task, not a reminder. Cancel it and schedule it at the new hour."
        else -> null
    }

    private fun setting(more: ScheduleReceipt.More, at: LocalDateTime, known: (String) -> Boolean): String? {
        val rule = if (more.repeat.isEmpty()) "" else Recurrence.normal(more.repeat)
        return when {
            rule == null -> "repeat is not an RFC 5545 rule of one hour or longer$NOT_SAVED"
            more.about.isNotEmpty() && !known(more.about) -> "about names no task or project action$NOT_SAVED"
            rule.isNotEmpty() && !Recurrence.begins(rule, at) -> begin(rule, at)
            else -> null
        }
    }

    private fun begin(rule: String, at: LocalDateTime): String {
        val first = Recurrence.next(rule, at, at)
        return if (first == null) "The rule in repeat has no occasion after this time$NOT_SAVED"
            else "The first occasion of this rule after the given time is $first: pass it as when$NOT_SAVED"
    }

    /** Pure: the same reminder at another time. Of a repeating one only the next occasion moves (NTF-10). */
    fun moved(e: ScheduleStore.Entry, at: LocalDateTime, text: String): ScheduleStore.Entry = e.copy(
        time = at.toString(), text = text.trim().ifEmpty { e.text }, enabled = true, missed = false,
        pinnedInstant = null, alarmReceivedAt = "", deliveryPath = "", lastStatus = "postponed", lastResult = "",
        offer = if (e.repeat.isEmpty()) "" else e.offer)
}
