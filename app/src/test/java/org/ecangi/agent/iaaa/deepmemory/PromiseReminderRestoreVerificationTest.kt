package org.ecangi.agent.iaaa.deepmemory

import org.ecangi.agent.iaaa.promises.PromiseKind
import org.ecangi.agent.iaaa.promises.PromiseRecord
import org.ecangi.agent.iaaa.schedule.ScheduleStore
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant

class PromiseReminderRestoreVerificationTest {
    private val minute = "2035-04-05T10:30"
    private val schedule = ScheduleStore.Entry("1234abcd", false, "2035-04-05T07:30", "Send notes",
        pinnedInstant = Instant.parse("2035-04-05T07:30:00Z"))
    private val pending = schedule.copy(awaitingActivation = true)
    private val other = schedule.copy(id = "abcd1234", text = "Unrelated local reminder")
    private val promise = PromiseRecord("fixture", PromiseKind.OWED_BY_OWNER,
        "Fixture", "fixture@example.invalid", "Send notes", null,
        "fixture-thread", "fixture-message", "I will send notes.", 1L,
        reminderHistory = mapOf(minute to schedule.id))

    private fun input(archive: List<ScheduleStore.Entry> = listOf(schedule), row: PromiseRecord = promise) =
        BackupExtras.Parsed(emptyMap(), emptyList(), emptyList(), emptyMap(), emptyList(),
            schedules = archive, promises = listOf(row))

    @Test fun missingOrDifferentPinnedTargetIsUnverifiedEvenWithSamePromise() {
        assertEquals(1, PromiseReminderRestoreVerification.missing(input(), JSONObject()) { listOf(other) })
        val wrong = pending.copy(pinnedInstant = schedule.pinnedInstant!!.plusSeconds(60))
        assertEquals(1, PromiseReminderRestoreVerification.missing(input(), JSONObject()) { listOf(wrong) })
        assertEquals(1, PromiseReminderRestoreVerification.missing(input(emptyList()), JSONObject()) {
            listOf(pending)
        })
        val legacy = schedule.copy(pinnedInstant = null)
        val legacyPending = legacy.copy(awaitingActivation = true)
        assertEquals(1, PromiseReminderRestoreVerification.missing(input(), null) { listOf(legacyPending) })
        assertEquals(0, PromiseReminderRestoreVerification.missing(input(listOf(legacy)), null) {
            listOf(legacyPending)
        })
        val daily = legacy.copy(daily = true, time = "07:30")
        assertEquals(1, PromiseReminderRestoreVerification.missing(input(listOf(daily)), null) {
            listOf(daily.copy(awaitingActivation = true))
        })
    }

    @Test fun onlyNewEnabledLinkAwaitsActivationAndUnrelatedOrUnknownAttemptsAreIgnored() {
        assertEquals(0, PromiseReminderRestoreVerification.missing(input(), JSONObject()) { listOf(other, pending) })
        assertEquals(1, PromiseReminderRestoreVerification.missing(input(), JSONObject()) { listOf(other, schedule) })
        assertEquals(0, PromiseReminderRestoreVerification.missing(input(), JSONObject().put(schedule.id, false)) {
            listOf(other, schedule)
        })
        assertEquals(1, PromiseReminderRestoreVerification.missing(input(), JSONObject().put(schedule.id, true)) {
            listOf(other, schedule)
        })
        val disabled = schedule.copy(enabled = false)
        assertEquals(0, PromiseReminderRestoreVerification.missing(input(listOf(disabled)), null) { listOf(disabled) })
        val unknown = promise.copy(reminderHistory = mapOf(minute to ""))
        assertEquals(0, PromiseReminderRestoreVerification.missing(input(row = unknown), null) {
            error("An explicitly unconfirmed attempt must not look for a target")
        })
    }
}
