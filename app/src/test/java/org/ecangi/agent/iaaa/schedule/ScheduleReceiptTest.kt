package org.ecangi.agent.iaaa.schedule

import org.ecangi.agent.iaaa.execution.StepVerifier
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZonedDateTime

class ScheduleReceiptTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun repeatingScheduleAndInstructionAreReadBackBeforeRegistration() {
        val file = File(tmp.root, "schedules.json")
        val store = ScheduleStore(file)
        val entry = store.add(true, "07:30", "Private test text", "1,4")
        var registered = 0
        val out = ScheduleReceipt.persisted("schedule_daily", store, entry) {
            assertEquals(entry, ScheduleStore(file).get(it.id))
            registered++
        }
        val args = JSONObject("""{"time":"7:30","instruction":"Private test text","days":"mon,jeu"}""")
        fun verify(a: JSONObject?) = StepVerifier.verify("schedule_daily", true, out.toString(), a).status
        assertEquals(1, registered)
        assertFalse(out.has("instruction"))
        assertFalse(out.getBoolean("delivery_verified"))
        assertEquals(StepVerifier.Status.VERIFIED, verify(args))
        assertEquals(StepVerifier.Status.EXECUTED, verify(null))
        listOf("time" to "07:31", "days" to "mon,fri", "instruction" to "Wrong text").forEach { (key, value) ->
            assertEquals(StepVerifier.Status.UNCONFIRMED, verify(JSONObject(args.toString()).put(key, value)))
        }
    }

    @Test fun onlyTheRequestedDisabledIdVerifiesAndALegacyIdAloneCannotVerify() {
        val store = ScheduleStore(File(tmp.root, "schedules.json"))
        val entry = store.add(false, "2050-05-24T12:00", "Test entry")
        val disabled = store.update(entry.id) { it.copy(enabled = false) }!!
        val out = ScheduleReceipt.persisted("cancel_schedule", store, disabled) { assertFalse(it.enabled) }.toString()
        assertTrue(StepVerifier.verify("cancel_schedule", true, out, JSONObject().put("id", entry.id)).verified)
        assertFalse(StepVerifier.verify("cancel_schedule", true, out, JSONObject().put("id", "different")).verified)
        assertFalse(StepVerifier.verify("schedule_daily", true, """{"id":"legacy"}""").verified)
        assertFalse(StepVerifier.verify("cancel_schedule", true, """{"cancelled":true}""").verified)
    }

    @Test fun failedOrReplacedReadbackDoesNotRegisterAStaleSchedule() {
        val store = ScheduleStore(File(tmp.root, "schedules.json"))
        val entry = store.add(false, "2050-05-24T12:00", "Test entry")
        store.update(entry.id) { it.copy(enabled = false) }
        var registered = false
        assertThrows(IllegalStateException::class.java) {
            ScheduleReceipt.persisted("remind_at", store, entry) { registered = true }
        }
        assertFalse(registered)
    }

    @Test fun previousGoodDataCannotValidateACorruptedPrimaryFile() {
        val key = javax.crypto.KeyGenerator.getInstance("AES").apply { init(128) }.generateKey()
        org.ecangi.agent.iaaa.deepmemory.DeviceKey.override = { key }
        try {
            val file = File(tmp.root, "schedules.json")
            val store = ScheduleStore(file)
            val entry = store.add(false, "2050-05-24T12:00", "Test entry")
            store.add(false, "2050-05-24T13:00", "Another entry") // backs up the first entry
            file.writeBytes(file.readBytes().also { it[it.lastIndex] = (it.last().toInt() xor 1).toByte() })
            assertEquals(entry, store.get(entry.id)) // normal reads can recover the previous data
            var registered = false
            assertThrows(org.ecangi.agent.iaaa.deepmemory.SecureJson.Damaged::class.java) {
                ScheduleReceipt.persisted("remind_at", store, entry) { registered = true }
            }
            assertFalse(registered)
        } finally { org.ecangi.agent.iaaa.deepmemory.DeviceKey.override = null }
    }

    @Test fun unknownDaysAreNotDroppedFromPartlyUnderstoodSchedules() {
        fun days(text: String) = ScheduleReceipt.requestedDays(JSONObject().put("days", text))
        assertEquals("1,4", days("الاثنين، jeudi"))
        assertEquals("1,2,3,4,5", days("jours de semaine"))
        assertEquals("", days(""))
        assertNull(days("mon,error"))
        assertNull(days("monopoly"))
        assertNull(days("mon,"))
    }

    @Test fun pinnedPromiseKeepsTheSameInstantThroughDispatchReopenAndZoneReplan() {
        val file = File(tmp.root, "promises-zone.json")
        val target = ZonedDateTime.parse("2050-12-22T07:00Z[UTC]")
        val newZone = ZoneId.of("America/New_York")
        val now = ZonedDateTime.parse("2050-12-20T18:00Z").withZoneSameInstant(newZone)
        val args = JSONObject().put("when", "2050-12-22T07:00").put("text", "Synthetic promise")
        val pin = ScheduleReceipt.PinnedReminder(target)
        val request = checkNotNull(ScheduleReceipt.requestedPinned(args, now, pin))
        val store = ScheduleStore(file)
        val receipt = ScheduleReceipt.recordReminder(store, request, args.getString("text")) {
            assertEquals(target.toInstant(), ScheduledWorker.alarmInstant(it, now.toLocalDateTime(), newZone))
        }
        val reopened = ScheduleStore(file).get(receipt.getString("id"))!!
        assertEquals(target.toInstant(), reopened.pinnedInstant)
        val imported = ScheduleStore.decodeTransfer(ScheduleStore.encode(reopened))
        listOf(newZone, ZoneId.of("UTC"), ZoneId.of("Asia/Beirut")).forEach { zone ->
            assertEquals(target.toInstant(), ScheduledWorker.alarmInstant(imported, now.toLocalDateTime(), zone))
        }
        assertEquals(target.toInstant(), ScheduleReceipt.recordedReminder(receipt)?.pinnedInstant)
        assertTrue(ScheduleReceipt.matches("remind_at", receipt, args))
        val wrong = receipt.put("pinned_instant", "2050-12-22T08:00:00Z")
        assertFalse(ScheduleReceipt.matches("remind_at", wrong, args))
        assertNull(ScheduledWorker.alarmInstant(imported.copy(enabled = false), now.toLocalDateTime(), newZone))
    }

    @Test fun ordinaryReminderKeepsLegacyClockAndMismatchCannotUsePinnedRequest() {
        val now = ZonedDateTime.parse("2050-12-20T18:00Z")
        val zone = ZoneId.of("America/New_York")
        val args = JSONObject().put("when", "2050-12-22T07:00")
        val old = checkNotNull(ScheduleReceipt.requestedReminder(args, now))
        assertNull(old.pinnedInstant)
        val entry = ScheduleStore.Entry("a", false, old.at.toString(), "Ordinary reminder")
        assertFalse(ScheduleStore.encode(entry).has("pinnedInstant"))
        assertEquals(Instant.parse("2050-12-22T12:00:00Z"),
            ScheduledWorker.alarmInstant(entry, LocalDateTime.parse("2050-12-20T18:00"), zone))
        val pin = ScheduleReceipt.PinnedReminder(ZonedDateTime.parse("2050-12-22T08:00Z"))
        assertNull(ScheduleReceipt.requestedPinned(args, now, pin))
        assertNull(ScheduleReceipt.requestedPinned(args.put("when", "2050-12-22T08:00").put("in_minutes", 4), now, pin))
    }

    /** P3: a relative request is bound to the device clock and the exact persisted minute, not model arithmetic. */
    @Test fun relativeReminderReceiptBindsDeviceTimeAndPersistedMinute() {
        val store = ScheduleStore(File(tmp.root, "relative.json"))
        val entry = store.add(false, "2026-12-10T17:04", "Test reminder")
        val receipt = ScheduleReceipt.persisted("remind_at", store, entry) { assertEquals(entry, it) }
            .put("requested_in_minutes", 5).put("device_time", "2026-12-10T16:59+02:00[Asia/Beirut]")
        val args = JSONObject().put("in_minutes", 5).put("text", "Test reminder")
        assertTrue("the relative request must match the persisted device-derived time",
            StepVerifier.verify("remind_at", true, receipt.toString(), args).verified)
        assertFalse(receipt.getBoolean("delivery_verified"))
    }

    @Test fun relativeReminderRejectsWrongMinuteOrDurationAndAmbiguousArguments() {
        val store = ScheduleStore(File(tmp.root, "relative.json"))
        val entry = store.add(false, "2026-12-10T17:04", "Test reminder")
        val receipt = ScheduleReceipt.persisted("remind_at", store, entry) {}
            .put("requested_in_minutes", 5).put("device_time", "2026-12-10T16:59+02:00[Asia/Beirut]")
        val args = JSONObject().put("in_minutes", 5).put("text", "Test reminder")
        fun verified(r: JSONObject, a: JSONObject) = StepVerifier.verify("remind_at", true, r.toString(), a).verified
        assertFalse(verified(JSONObject(receipt.toString()).put("time", "2026-12-10T17:16"), args))
        assertFalse(verified(JSONObject(receipt.toString()).put("requested_in_minutes", 17), args))
        assertFalse(verified(receipt, JSONObject(args.toString()).put("in_minutes", 17)))
        assertFalse(verified(receipt, JSONObject(args.toString()).put("when", "2026-12-10T17:04")))
        assertFalse(verified(receipt, JSONObject(args.toString()).put("in_minutes", "5")))
    }

    @Test fun realRelativeReminderUsesDeviceMinuteAndRegistersExactlyThePersistedEntry() {
        val store = ScheduleStore(File(tmp.root, "relative-real.json"))
        val now = java.time.ZonedDateTime.parse("2026-12-10T23:58:34+02:00[Asia/Beirut]")
        val args = JSONObject().put("in_minutes", 5).put("text", "Private reminder")
        val requested = ScheduleReceipt.requestedReminder(args, now)!!
        var registered = 0
        val out = ScheduleReceipt.recordReminder(store, requested, args.getString("text")) {
            assertEquals(it, store.get(it.id))
            assertEquals("2026-12-11T00:03", it.time)
            registered++
        }
        assertEquals(1, registered)
        assertEquals("2026-12-11T00:03", out.getString("time"))
        assertEquals("2026-12-10T23:58+02:00[Asia/Beirut]", out.getString("device_time"))
        assertEquals(5, out.getInt("requested_in_minutes"))
        assertFalse(out.getBoolean("delivery_verified"))
        assertTrue(StepVerifier.verify("remind_at", true, out.toString(), args).verified)
        assertEquals("Asia/Beirut", ScheduleReceipt.recordedReminder(out)?.zone)
    }

    @Test fun invalidOrUnrepresentableReminderArgumentsAreRejectedBeforePersistence() {
        val now = java.time.ZonedDateTime.parse("2026-12-10T16:59:23+02:00[Asia/Beirut]")
        fun request(a: JSONObject) = ScheduleReceipt.requestedReminder(a, now)
        assertNull(request(JSONObject()))
        for (v in listOf(0, -1, "5", 1.5)) assertNull(request(JSONObject().put("in_minutes", v)))
        assertNull(request(JSONObject().put("when", "2026-12-10T17:04").put("in_minutes", 5)))
        assertNull(request(JSONObject().put("when", "2026-12-10T16:59")))
        assertEquals("2026-12-10T17:04", request(JSONObject().put("when", "2026-12-10T17:04"))?.at.toString())
        // Current worker resolves a repeated local minute with the earlier offset; do not pretend it can store the
        // later one.
        val overlap = java.time.ZonedDateTime.parse("2026-11-01T01:58-04:00[America/New_York]")
        assertNull(ScheduleReceipt.requestedReminder(JSONObject().put("in_minutes", 5), overlap))
    }

    @Test fun reminderRegistrationFailureReturnsSpecificFailureWithoutInventingDelivery() {
        val store = ScheduleStore(File(tmp.root, "reminder-failure.json"))
        val now = java.time.ZonedDateTime.parse("2026-12-10T23:07:25+02:00[Asia/Beirut]")
        val args = JSONObject().put("in_minutes", 2).put("text", "اشرب الماء")
        val requested = ScheduleReceipt.requestedReminder(args, now)!!
        val out = ScheduleReceipt.recordReminder(store, requested, args.getString("text")) {
            throw SecurityException("fixture: exact alarm unavailable")
        }
        assertEquals("error", out.getString("status"))
        assertEquals("ALARM_REGISTRATION_FAILED", out.getJSONObject("error").getString("code"))
        assertEquals("2026-12-10T23:09", out.getString("time"))
        assertFalse(out.getBoolean("delivery_verified"))
        assertFalse(StepVerifier.verify("remind_at", true, out.toString(), args).verified)
        assertEquals("2026-12-10T23:09", store.all().single().time)
        assertEquals("registration_failed", store.all().single().lastStatus)
        val saved = ScheduleStore.encode(store.all().single())
        assertEquals("failed", saved.optString("alarmRegistration"))
        assertTrue(saved.optString("alarmRegisteredAt").isNotBlank())
        assertEquals("ALARM_REGISTRATION_FAILED:SecurityException", saved.optString("registrationDetail"))
        assertEquals("ALARM_REGISTRATION_FAILED:SecurityException", out.optString("registration_detail"))
    }

    @Test fun ownersTwoMinuteExampleIsRegisteredAtExactly2309() {
        val store = ScheduleStore(File(tmp.root, "water.json"))
        val now = java.time.ZonedDateTime.parse("2026-12-10T23:07:25+02:00[Asia/Beirut]")
        val args = JSONObject().put("in_minutes", 2).put("text", "اشرب الماء")
        val requested = ScheduleReceipt.requestedReminder(args, now)!!
        val out = ScheduleReceipt.recordReminder(store, requested, args.getString("text")) {
            assertEquals("2026-12-10T23:09", it.time)
        }
        assertEquals("2026-12-10T23:09", out.getString("time"))
        assertEquals("2026-12-10T23:09", ScheduleReceipt.recordedReminder(out)?.time)
        assertFalse(out.getBoolean("delivery_verified"))
    }

    @Test fun relativeDeadlineUsesRequestMinuteEvenWhenModelTakesTime() {
        val start = java.time.ZonedDateTime.parse("2026-12-10T23:07:25+02:00[Asia/Beirut]")
        val args = JSONObject().put("in_minutes", 2).put("text", "اشرب الماء")
        val reference = ScheduleReceipt.requestedReminder(args, start.plusMinutes(1), start)!!
        assertEquals("2026-12-10T23:09", reference.at.toString())
        assertEquals("2026-12-10T23:07+02:00[Asia/Beirut]", reference.deviceMinute.toString())
        assertNull(ScheduleReceipt.requestedReminder(args, start.plusMinutes(3), start))
        assertEquals(2L, ScheduleReceipt.explicitMinutes("ذكّرني بعد دقيقتين أن أشرب الماء"))
        assertEquals(2L, ScheduleReceipt.explicitMinutes("ذكّرني بعد ٢ دقيقة أن أشرب الماء"))
        assertNull(ScheduleReceipt.explicitMinutes("ذكّرني بعد دقيقتين ثم بعد 5 دقائق"))
    }

    @Test fun aRepeatingReminderIsVerifiedWithItsRuleAndItsSubject() {
        val store = ScheduleStore(File(tmp.root, "repeat.json"))
        val now = ZonedDateTime.parse("2027-01-01T08:00+02:00[Asia/Beirut]")
        val args = JSONObject().put("when", "2027-01-04T09:00").put("text", "دواء")
            .put("repeat", "freq=weekly;byday=mo").put("about", "task:t1")
        val requested = ScheduleReceipt.requestedReminder(args, now)!!
        val out = ScheduleReceipt.recordReminder(store, requested, "دواء",
            ScheduleReceipt.More("FREQ=WEEKLY;BYDAY=MO", "task:t1")) {}
        val saved = store.all().single()
        assertEquals("FREQ=WEEKLY;BYDAY=MO", saved.repeat)
        assertEquals("2027-01-04T09:00", saved.anchor)
        assertEquals("task:t1", saved.about)
        assertEquals(saved, ScheduleStore.decode(ScheduleStore.encode(saved)))
        assertTrue(ScheduleReceipt.matches("remind_at", out, args))
        assertFalse(ScheduleReceipt.matches("remind_at", out, JSONObject(args.toString()).put("repeat", "FREQ=DAILY")))
        assertFalse(ScheduleReceipt.matches("remind_at", out, JSONObject(args.toString()).put("about", "task:t2")))
    }

    @Test fun aMovedReminderStaysTheSameOneAndNoSecondIsMade() {
        val store = ScheduleStore(File(tmp.root, "move.json"))
        val first = store.add(false, "2027-01-04T09:00", "دواء", tie = ScheduleStore.Tie("FREQ=DAILY"))
        val now = ZonedDateTime.parse("2027-01-04T08:00+02:00[Asia/Beirut]")
        val args = JSONObject().put("when", "2027-01-04T11:30").put("id", first.id)
        val requested = ScheduleReceipt.requestedReminder(args, now)!!
        val out = ScheduleReceipt.recordReminder(store, requested, "", ScheduleReceipt.More(move = first.id)) {}
        val moved = store.all().single()
        assertEquals(first.id to "2027-01-04T11:30", moved.id to moved.time)
        assertEquals("دواء", moved.text)
        assertEquals("FREQ=DAILY" to "2027-01-04T09:00", moved.repeat to moved.anchor)
        assertTrue(ScheduleReceipt.matches("remind_at", out, args))
        assertFalse(ScheduleReceipt.matches("remind_at", out, JSONObject(args.toString()).put("id", "other")))
        assertThrows(IllegalStateException::class.java) {
            ScheduleReceipt.recordReminder(store, requested, "", ScheduleReceipt.More(move = "none")) {}
        }
    }
}
