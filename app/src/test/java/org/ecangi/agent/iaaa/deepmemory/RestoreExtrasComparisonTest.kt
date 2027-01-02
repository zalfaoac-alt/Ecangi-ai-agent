package org.ecangi.agent.iaaa.deepmemory

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class RestoreExtrasComparisonTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun aBackupWithoutPortableLedgersCannotInventLedgerRestorationCounts() {
        val input = MemoryRestoreInput(JSONArray(), JSONObject(), emptyList(), JSONArray())
        val actual = MemoryRestoreVerification.Actual(FactStore(File(temp.root, "facts.json")),
            JSONObject(), emptyList(), emptyList(), null, null)
        val baseline = MemoryRestoreVerification.Baseline(JSONObject())
        val tally = RestoreTally()
        tally.preserved = 3
        RestoreExtrasComparison(input, actual, baseline, RestoreDigests.forBaseline(baseline.o), tally).compare()
        assertEquals(3, tally.preserved)
        assertEquals(0, tally.restored)
        assertEquals(0, tally.excluded)
        assertEquals(emptyMap<String, Int>(), tally.missing)
    }
    @Test fun aRestoreOfAnotherUsageDayCannotCertifyMissingLocalLedgersOrSettings() {
        val oldKey = DeviceKey.override
        DeviceKey.override = { javax.crypto.spec.SecretKeySpec(ByteArray(32) { 9 }, "AES") }
        try {
            val setting = BackupExtras.SETTINGS.first()
            val choice = setting.allowed!!.first()
            val localSettings = object : BackupExtras.SettingsAccess {
                override fun read(store: String, key: String): Any? =
                    if (store == setting.store && key == setting.key) choice else null
                override fun writeIfAbsent(store: String, key: String, value: Any) = false
            }
            val absentSettings = object : BackupExtras.SettingsAccess {
                override fun read(store: String, key: String): Any? = null
                override fun writeIfAbsent(store: String, key: String, value: Any) = false
            }
            val before = BackupExtras.Stores.of(temp.newFolder(), localSettings)
            val after = BackupExtras.Stores.of(temp.newFolder(), absentSettings)
            val day = java.time.LocalDate.of(2026, 12, 1)
            val incomingDay = day.plusDays(1)
            val dayValue = org.ecangi.agent.iaaa.UsageLedger.Day(1, 3, 0, 1)
            before.usage.mergeDays(mapOf(day to dayValue))
            after.usage.mergeDays(mapOf(incomingDay to dayValue))
            before.sources.mergeFrom(listOf(org.ecangi.agent.iaaa.SourceLedger.Entry("fixture-source",
                "https://fixture.invalid/page", 1, 200, "a".repeat(64), 50)))
            before.events.record(org.ecangi.agent.iaaa.selfimprove.FailureLog.Kind.TOOL_FAILURE,
                "fixture", "synthetic event", now = 1)
            before.decisions.set("fixture", org.ecangi.agent.iaaa.selfimprove.ImprovementProposals.Status.APPROVED)
            val facts = FactStore(File(temp.root, "facts-preserve.json"))
            fun actual(stores: BackupExtras.Stores) = MemoryRestoreVerification.Actual(
                facts, JSONObject(), emptyList(), emptyList(), null, stores)
            val baseline = MemoryRestoreVerification.Baseline.capture(actual(before))
            val input = MemoryRestoreInput(JSONArray(), JSONObject(), emptyList(), JSONArray(), extras =
                BackupExtras.Parsed(mapOf(incomingDay to dayValue), emptyList(), emptyList(), emptyMap(), emptyList()))
            val result = MemoryRestoreVerification.verify(input, actual(after), baseline)
            assertEquals(setOf("usage days (1)", "sources (1)", "improvement events (1)", "decisions (1)",
                "settings (1)"),
                result.missing.toSet())
        } finally {
            DeviceKey.override = oldKey
        }
    }

    @Test fun importingAnUnrelatedReminderCannotCertifyLossOfAnExistingLocalReminder() {
        val oldKey = DeviceKey.override
        DeviceKey.override = { javax.crypto.spec.SecretKeySpec(ByteArray(32) { 9 }, "AES") }
        try {
            val settings = object : BackupExtras.SettingsAccess {
                override fun read(store: String, key: String): Any? = null
                override fun writeIfAbsent(store: String, key: String, value: Any) = false
            }
            val before = BackupExtras.Stores.of(temp.newFolder(), settings)
            val after = BackupExtras.Stores.of(temp.newFolder(), settings)
            before.schedules.add(false, "2026-12-29T09:00", "synthetic local reminder")
            val incoming = org.ecangi.agent.iaaa.schedule.ScheduleStore.Entry("fixture-incoming", false,
                "2026-12-29T11:00", "synthetic incoming reminder")
            after.schedules.importForOwnerReview(listOf(incoming))
            val extras = BackupExtras.Parsed(emptyMap(), emptyList(), emptyList(), emptyMap(), emptyList(),
                schedules = listOf(incoming))
            val input = MemoryRestoreInput(JSONArray(), JSONObject(), emptyList(), JSONArray(), extras = extras)
            val facts = FactStore(File(temp.root, "facts-reminder.json"))
            fun actual(stores: BackupExtras.Stores) = MemoryRestoreVerification.Actual(
                facts, JSONObject(), emptyList(), emptyList(), null, stores)
            val baseline = MemoryRestoreVerification.Baseline.capture(actual(before), incoming = extras)
            val result = MemoryRestoreVerification.verify(input, actual(after), baseline)
            assertEquals(listOf("local reminders (1)"), result.missing)
        } finally {
            DeviceKey.override = oldKey
        }
    }

    @Test fun aFullEventLedgerMayEvictOnlyItsDemonstrablyOldestEvent() {
        val oldKey = DeviceKey.override
        DeviceKey.override = { javax.crypto.spec.SecretKeySpec(ByteArray(32) { 9 }, "AES") }
        try {
            val settings = object : BackupExtras.SettingsAccess {
                override fun read(store: String, key: String): Any? = null
                override fun writeIfAbsent(store: String, key: String, value: Any) = false
            }
            val before = BackupExtras.Stores.of(temp.newFolder(), settings)
            val after = BackupExtras.Stores.of(temp.newFolder(), settings)
            val kind = org.ecangi.agent.iaaa.selfimprove.FailureLog.Kind.TOOL_FAILURE
            val limit = org.ecangi.agent.iaaa.selfimprove.FailureLog.MAX_EVENTS
            val local = (1..limit).map { org.ecangi.agent.iaaa.selfimprove.FailureLog.Event(it.toLong(),
                kind, "fixture", "event $it") }
            before.events.mergeFrom(local)
            after.events.mergeFrom(local)
            val incoming = org.ecangi.agent.iaaa.selfimprove.FailureLog.Event(limit + 1L, kind, "fixture", "new")
            after.events.mergeFrom(listOf(incoming))
            val extras = BackupExtras.Parsed(emptyMap(), emptyList(), listOf(incoming), emptyMap(), emptyList())
            val input = MemoryRestoreInput(JSONArray(), JSONObject(), emptyList(), JSONArray(), extras = extras)
            val facts = FactStore(File(temp.root, "facts-events.json"))
            fun actual(stores: BackupExtras.Stores) = MemoryRestoreVerification.Actual(
                facts, JSONObject(), emptyList(), emptyList(), null, stores)
            val baseline = MemoryRestoreVerification.Baseline.capture(actual(before), incoming = extras)
            val result = MemoryRestoreVerification.verify(input, actual(after), baseline)
            assertEquals(emptyList<String>(), result.missing)
            assertEquals(1, result.restored)
        } finally {
            DeviceKey.override = oldKey
        }
    }

    @Test fun localSourceIdentityAndMetadataAreCheckedEvenWhenUrlAndContentHashMatch() {
        val oldKey = DeviceKey.override
        DeviceKey.override = { javax.crypto.spec.SecretKeySpec(ByteArray(32) { 9 }, "AES") }
        try {
            val settings = object : BackupExtras.SettingsAccess {
                override fun read(store: String, key: String): Any? = null
                override fun writeIfAbsent(store: String, key: String, value: Any) = false
            }
            val before = BackupExtras.Stores.of(temp.newFolder(), settings)
            val after = BackupExtras.Stores.of(temp.newFolder(), settings)
            val source = org.ecangi.agent.iaaa.SourceLedger.Entry("fixture-source", "https://fixture.invalid/page",
                1, 200, "c".repeat(64), 50, mapOf("title" to "original synthetic title"))
            before.sources.mergeFrom(listOf(source))
            after.sources.mergeFrom(listOf(source.copy(meta = emptyMap())))
            val day = java.time.LocalDate.of(2026, 12, 1)
            val value = org.ecangi.agent.iaaa.UsageLedger.Day(1, 2, 0, 1)
            after.usage.mergeDays(mapOf(day to value))
            val extras = BackupExtras.Parsed(mapOf(day to value), emptyList(), emptyList(), emptyMap(), emptyList())
            val input = MemoryRestoreInput(JSONArray(), JSONObject(), emptyList(), JSONArray(), extras = extras)
            val facts = FactStore(File(temp.root, "facts-metadata.json"))
            fun actual(stores: BackupExtras.Stores) = MemoryRestoreVerification.Actual(
                facts, JSONObject(), emptyList(), emptyList(), null, stores)
            val baseline = MemoryRestoreVerification.Baseline.capture(actual(before), incoming = extras)
            assertEquals(listOf("sources (1)"), MemoryRestoreVerification.verify(input, actual(after), baseline)
                .missing)
        } finally {
            DeviceKey.override = oldKey
        }
    }

}
