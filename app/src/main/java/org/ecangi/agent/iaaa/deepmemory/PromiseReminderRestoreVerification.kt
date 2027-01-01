package org.ecangi.agent.iaaa.deepmemory

import org.ecangi.agent.iaaa.schedule.ScheduleStore
import org.json.JSONObject

/** Final restore verification is read-only and independent of the stage's immediate write-readback. */
internal object PromiseReminderRestoreVerification {
    const val SECTION = "linked promise reminders"
    const val BASELINE = "linkedPromiseReminderIds"

    private fun ids(incoming: BackupExtras.Parsed) = incoming.promises.asSequence()
        .flatMap { it.reminderHistory.values.asSequence() }.filter { it.isNotEmpty() }.toSet()

    fun capture(incoming: BackupExtras.Parsed?, schedules: ScheduleStore): JSONObject {
        val linked = incoming?.let(::ids).orEmpty()
        if (linked.isEmpty()) return JSONObject()
        val saved = schedules.transferSnapshot().filter { it.id in linked }
        return JSONObject().apply { saved.forEach { put(it.id, it.awaitingActivation) } }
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
        return linked.count { id -> !matches(expected[id], saved[id], previouslyLocal) }
    }

    private fun matches(
        archived: ScheduleStore.Entry?, persisted: ScheduleStore.Entry?, previouslyLocal: JSONObject?
    ): Boolean {
        if (archived == null || persisted == null) return false
        val awaiting = previouslyLocal?.optBoolean(archived.id, archived.enabled) ?: archived.enabled
        // A legacy unpinned schedule may be restored unchanged, but a missing or changed existing pin never passes.
        val sameSchedule = persisted.copy(awaitingActivation = false) == archived
        return !archived.daily && sameSchedule && persisted.awaitingActivation == awaiting
    }
}
