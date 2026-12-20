package org.ecangi.agent.iaaa.deepmemory

import org.ecangi.agent.iaaa.schedule.ScheduleStore
import org.json.JSONObject

/** Final restore verification is read-only and independent of the stage's immediate write-readback. */
internal object PromiseReminderRestoreVerification {
    const val SECTION = "linked promise reminders"
    const val BASELINE = "linkedPromiseReminderIds"

    private fun ids(incoming: BackupExtras.Parsed) = incoming.promises.asSequence()
        .flatMap { it.reminderHistory.values.asSequence() }.filter { it.isNotEmpty() }.toSet()

    fun capture(incoming: BackupExtras.Parsed?, schedules: ScheduleStore): JSONObject = JSONObject().apply {
        val linked = incoming?.let(::ids).orEmpty()
        if (linked.isNotEmpty()) {
            schedules.transferSnapshot().forEach { if (it.id in linked) put(it.id, it.awaitingActivation) }
        }
    }

    fun verify(
        incoming: BackupExtras.Parsed, baseline: JSONObject, store: ScheduleStore?, report: MutableMap<String, Int>
    ) {
        val count = missing(incoming, baseline.optJSONObject(BASELINE)) { checkNotNull(store).transferSnapshot() }
        if (count > 0) report[SECTION] = count
    }

    internal fun missing(
        incoming: BackupExtras.Parsed, previouslyLocal: JSONObject?, current: () -> List<ScheduleStore.Entry>
    ): Int {
        val linked = ids(incoming)
        if (linked.isEmpty()) return 0
        val expected = incoming.schedules.associateBy { it.id }
        val saved = current().associateBy { it.id }
        return linked.count { id ->
            val archived = expected[id]
            val persisted = saved[id]
            archived == null || archived.pinnedInstant == null || persisted == null ||
                persisted.copy(awaitingActivation = false) != archived ||
                persisted.awaitingActivation != (previouslyLocal?.optBoolean(id, archived.enabled) ?: archived.enabled)
        }
    }
}
