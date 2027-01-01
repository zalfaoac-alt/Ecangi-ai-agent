package org.ecangi.agent.iaaa.deepmemory

import org.ecangi.agent.iaaa.UsageLedger
import org.ecangi.agent.iaaa.provider.BackupModel
import org.ecangi.agent.iaaa.provider.DynamicProviderRegistry
import org.ecangi.agent.iaaa.provider.current
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.LocalDate

/** PV-04: storage of the providers that cannot be opened never keeps the rest of his memory from coming back. */
class DynamicProviderRestoreTest {
    @get:Rule val folder = TemporaryFolder()
    private fun registry() = DynamicProviderRegistry(Doors(open = true))
    private fun model(name: String = "New provider") =
        checkNotNull(BackupModel.of(name, "https://new.example.invalid/v1", "other-model", "1", "2"))

    /** Storage that opens or not, as [open] says. */
    private class Doors(var open: Boolean) : DynamicProviderRegistry.Records {
        var data = ""
        override fun read(): String { check(open) { "unavailable" }; return data }
        override fun write(value: String) { check(open) { "unavailable" }; data = value }
    }

    @Test fun storageThatCannotBeOpenedIsNamedLeftAloneAndRestoredLater() {
        val source = registry()
        source.add(model(), "source-test-key", true)
        val rows = DynamicProviderBackup.export(source)
        val doors = Doors(open = true)
        val dest = DynamicProviderRegistry(doors)
        val own = dest.add(model("Local only"), "local-test-key", true)
        val sealed = doors.data
        doors.open = false
        val before = DynamicProviderRestore.before(dest)
        assertEquals(0, DynamicProviderBackup.restore(dest, rows))
        assertTrue(DynamicProviderRestore.verify(dest, rows, before).unreadable)
        assertEquals("nothing was changed", sealed, doors.data)
        doors.open = true
        val opened = DynamicProviderRestore.verify(dest, rows, before)
        assertEquals("open again: asked for once more", 1, opened.missing)
        assertEquals(1, DynamicProviderBackup.restore(dest, rows))
        assertEquals(DynamicProviderBackup.Result(kept = 1), DynamicProviderRestore.verify(dest, rows, before))
        assertTrue(dest.current(own))
    }

    @Test fun withoutProviderSettingsInTheBackupTheStorageIsNotAsked() {
        val dest = DynamicProviderRegistry(Doors(open = false))
        assertEquals(DynamicProviderBackup.Result(), DynamicProviderRestore.verify(dest, JSONArray(), null))
    }

    @Test fun aLossStillCountsAsALoss() {
        val source = registry()
        source.add(model(), "source-test-key", true)
        val rows = DynamicProviderBackup.export(source)
        val dest = registry()
        assertEquals(1, DynamicProviderRestore.verify(dest, rows, DynamicProviderRestore.before(dest)).missing)
        assertEquals(1, DynamicProviderRestore.verify(dest, rows, null).missing)
    }

    private object NoSettings : BackupExtras.SettingsAccess {
        override fun read(store: String, key: String): Any? = null
        override fun writeIfAbsent(store: String, key: String, value: Any) = false
    }

    @Test fun theWholeRestoreIsVerifiedAndSaysWhatWasLeft() {
        val day = LocalDate.of(2026, 12, 1)
        val from = registry().apply { add(model(), "source-test-key", true) }
        val source = BackupExtras.Stores.of(folder.newFolder(), NoSettings, from)
        source.usage.mergeDays(mapOf(day to UsageLedger.Day(3, 100, 10, 50)))
        val parsed = checkNotNull(BackupExtras.parse(JSONObject(BackupExtras.export(source).toString())))
        val input = MemoryRestoreInput(JSONArray(), JSONObject(), emptyList(), JSONArray(), null, parsed)
        val dir = folder.newFolder()
        val doors = Doors(open = false)
        val dest = BackupExtras.Stores.of(dir, NoSettings, DynamicProviderRegistry(doors))
        val actual = MemoryRestoreVerification.Actual(
            FactStore(File(dir, "facts.json")), JSONObject(), emptyList(), emptyList(),
            org.ecangi.agent.iaaa.SovereignMemory.Snapshot(emptyList(), emptyList()), dest)
        val baseline = MemoryRestoreVerification.Baseline.capture(actual, incoming = parsed)
        BackupExtras.restore(dest, parsed)
        assertEquals(3, dest.usage.day(day)?.calls?.toInt())
        for (begun in listOf(baseline, null)) {
            val result = MemoryRestoreVerification.verify(input, actual, begun)
            assertEquals(emptyList<String>(), result.missing)
            assertTrue(result.left.startsWith(" Not restored: provider settings."))
        }
        doors.open = true
        assertEquals("open again, so it is asked for", listOf("provider settings (1)"),
            MemoryRestoreVerification.verify(input, actual, baseline).missing)
        BackupExtras.restore(dest, parsed)
        val whole = MemoryRestoreVerification.verify(input, actual, baseline)
        assertEquals(emptyList<String>(), whole.missing)
        assertEquals("", whole.left)
    }
}
