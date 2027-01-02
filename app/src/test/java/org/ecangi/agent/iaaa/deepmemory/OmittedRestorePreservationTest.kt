package org.ecangi.agent.iaaa.deepmemory

import org.ecangi.agent.iaaa.SovereignMemory
import org.ecangi.agent.iaaa.UsageLedger
import org.ecangi.agent.iaaa.provider.BackupModel
import org.ecangi.agent.iaaa.provider.DynamicProviderRegistry
import org.ecangi.agent.iaaa.promises.PromiseKind
import org.ecangi.agent.iaaa.promises.PromiseRecord
import org.json.JSONArray
import org.json.JSONObject
import org.junit.*
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.LocalDate

class OmittedRestorePreservationTest {
    @get:Rule val temp = TemporaryFolder()
    private var priorKey: (() -> javax.crypto.SecretKey?)? = null
    @Before fun setup() {
        priorKey = DeviceKey.override
        DeviceKey.override = { javax.crypto.spec.SecretKeySpec(ByteArray(32) { 12 }, "AES") }
    }
    @After fun cleanup() { DeviceKey.override = priorKey }

    private class Records : DynamicProviderRegistry.Records {
        private var data = ""
        override fun read() = data
        override fun write(value: String) { data = value }
    }
    private val input = MemoryRestoreInput(JSONArray(), JSONObject(), emptyList(), JSONArray())
    private fun local(settings: Boolean = false): BackupExtras.Stores {
        val access = object : BackupExtras.SettingsAccess {
            override fun read(store: String, key: String): Any? =
                if (settings && BackupExtras.SETTINGS.any { it.store == store && it.key == key }) "fixture" else null
            override fun writeIfAbsent(store: String, key: String, value: Any) = false
        }
        val registry = DynamicProviderRegistry(Records())
        if (settings) registry.add(BackupModel.of("Fixture", "https://fixture.invalid/v1", "test", "1", "2")!!,
            "synthetic-key", false)
        return BackupExtras.Stores.of(temp.newFolder(), access, registry)
    }
    private fun actual(stores: BackupExtras.Stores?, notes: SovereignMemory.Snapshot? = null) =
        MemoryRestoreVerification.Actual(FactStore(File(temp.root, "facts.json")), JSONObject(),
            emptyList(), emptyList(), notes, stores)

    private fun populated(): BackupExtras.Stores = local(settings = true).also { s ->
        s.usage.mergeDays(mapOf(LocalDate.parse("2026-12-01") to UsageLedger.Day(1, 2, 0, 3)))
        s.schedules.add(false, "2035-04-05T07:30", "synthetic local")
        s.promises.restore(listOf(PromiseRecord("fixture", PromiseKind.OWED_BY_OWNER, "Fixture",
            "fixture@example.invalid", "synthetic promise", null, "thread", "message", "I will do it.", 1L)))
    }

    @Test fun noExtrasInBackupDoesNotCertifyLossOfLocalUsageRemindersPromisesSettingsOrProviders() {
        val original = populated()
        val baseline = MemoryRestoreVerification.Baseline.capture(actual(original))
        assertEquals(emptyList<String>(), MemoryRestoreVerification.verify(input, actual(original), baseline).missing)
        val result = MemoryRestoreVerification.verify(input, actual(local()), baseline)
        for (section in listOf("usage days", "local reminders", "promises", "settings", "provider settings"))
            assertTrue("$section missing but reported as verified: ${result.missing}",
                result.missing.any { it.startsWith(section) })
    }

    @Test fun omittedInputCannotExcuseMissingReadbackOfCapturedLedgers() {
        val baseline = MemoryRestoreVerification.Baseline.capture(actual(populated()))
        val result = MemoryRestoreVerification.verify(input, actual(null), baseline)
        assertTrue(result.missing.toString(), result.missing.any { it.contains("unreadable") })
    }

    @Test fun anEmptyCapturedNotesStoreStillRequiresReadableFinalSnapshot() {
        val notes = SovereignMemory.Snapshot(emptyList(), emptyList())
        val baseline = MemoryRestoreVerification.Baseline.capture(actual(null, notes))
        assertTrue(MemoryRestoreVerification.verify(input, actual(null), baseline).missing.any {
            it.startsWith("explicit notes") })
        assertEquals(emptyList<String>(), MemoryRestoreVerification.verify(input, actual(null, notes), baseline)
            .missing)
    }

    @Test fun emptyIncomingExtrasStillDetectLocalReminderAndPromiseLoss() {
        val original = populated()
        val empty = BackupExtras.Parsed(emptyMap(), emptyList(), emptyList(), emptyMap(), emptyList())
        val baseline = MemoryRestoreVerification.Baseline.capture(actual(original), incoming = empty)
        val result = MemoryRestoreVerification.verify(
            MemoryRestoreInput(JSONArray(), JSONObject(), emptyList(), JSONArray(), extras = empty), actual(local()),
                baseline)
        assertTrue(result.missing.toString(), result.missing.any { it.startsWith("local reminders") })
        assertTrue(result.missing.toString(), result.missing.any { it.startsWith("promises") })
    }
    @Test fun anAlreadyUnreadableOmittedSettingDoesNotPreventOtherRecoveryButIsNeverCertified() {
        val access = object : BackupExtras.SettingsAccess {
            override fun read(store: String, key: String): Any? = throw java.io.IOException(
                "synthetic unavailable store")
            override fun writeIfAbsent(store: String, key: String, value: Any) = error("must not write")
        }
        val store = BackupExtras.Stores.of(temp.newFolder(), access)
        val here = actual(store)
        val baseline = MemoryRestoreVerification.Baseline.capture(here, attemptedNotes = true)
        val result = MemoryRestoreVerification.verify(input, here, baseline)
        assertEquals(emptyList<String>(), result.missing)
        assertTrue(result.left.contains("Local preservation not verified"))
        assertTrue(result.left.contains("settings"))
        assertTrue(result.left.contains("explicit notes"))
        val incoming = BackupExtras.Parsed(emptyMap(), emptyList(), emptyList(), emptyMap(), emptyList())
        assertTrue(runCatching { MemoryRestoreVerification.Baseline.capture(here, incoming = incoming) }.isFailure)
    }

    @Test fun aPreviouslyReadableProviderRegistryCannotBecomeUnreadableAndStillVerify() {
        var available = true
        val records = object : DynamicProviderRegistry.Records {
            private var data = ""
            override fun read(): String { check(available); return data }
            override fun write(value: String) { data = value }
        }
        val registry = DynamicProviderRegistry(records)
        registry.add(BackupModel.of("Fixture", "https://fixture.invalid/v1", "test", "1", "2")!!,
            "synthetic-key", false)
        val before = DynamicProviderRestore.before(registry)
        available = false
        val result = DynamicProviderRestore.verify(registry, JSONArray(), before)
        assertTrue(result.unreadable)
        assertEquals(1, result.missing)
    }

    @Test fun anOldNonNullCheckpointWithoutLocalSectionsCannotClaimTheirPreservation() {
        val world = actual(populated(), SovereignMemory.Snapshot(emptyList(), emptyList()))
        val captured = MemoryRestoreVerification.Baseline.capture(world, attemptedNotes = true)
        val oldJson = JSONObject(captured.encode())
        listOf("notes", "noteTombstones", "localSchedules", "promises", "usage", "sources", "sourceMetadata",
            "events", "eventTimes", "decisions", "learned", "settings", DynamicProviderBackup.FIELD).forEach {
                oldJson.remove(it) }
        val old = MemoryRestoreVerification.Baseline(oldJson)
        val checkpoint = File(temp.root, "old-baseline.enc")
        MemoryRestoreVerification.Baseline.write(checkpoint, old)
        val sealedBefore = checkpoint.readBytes()
        val reopened = requireNotNull(MemoryRestoreVerification.Baseline.read(checkpoint))
        val result = MemoryRestoreVerification.verify(input, world, reopened)
        assertEquals(emptyList<String>(), result.missing)
        assertTrue(result.left, result.left.contains("Local preservation not verified"))
        assertTrue(result.left.contains("explicit notes"))
        assertTrue(result.left.contains("local reminders"))
        assertTrue(result.left.contains("usage"))
        assertTrue(old.o.similar(reopened.o))
        assertArrayEquals(sealedBefore, checkpoint.readBytes())
        assertTrue(old.o.similar(requireNotNull(MemoryRestoreVerification.Baseline.read(checkpoint)).o))
        assertEquals("", MemoryRestoreVerification.verify(input, world, captured).left)
    }
}
