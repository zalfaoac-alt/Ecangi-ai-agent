package org.ecangi.agent.iaaa.deepmemory

import org.ecangi.agent.iaaa.UsageLedger
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.LocalDate
import javax.crypto.spec.SecretKeySpec

class RestoreUsageRecoveryTest {
    @get:Rule val temp = TemporaryFolder()
    private val settings = object : BackupExtras.SettingsAccess {
        override fun read(store: String, key: String): Any? = null
        override fun writeIfAbsent(store: String, key: String, value: Any) = false
    }
    private var priorKey: (() -> javax.crypto.SecretKey?)? = null
    @Before fun useSyntheticKey() {
        priorKey = DeviceKey.override
        DeviceKey.override = { SecretKeySpec(ByteArray(32) { 8 }, "AES") }
    }
    @After fun restoreKey() { DeviceKey.override = priorKey }

    private val day = LocalDate.of(2026, 1, 2)
    private val value = UsageLedger.Day(5, 12, 2, 7, true)
    private fun stores() = BackupExtras.Stores.of(temp.newFolder(), settings)
    private fun baseline(before: BackupExtras.Stores): MemoryRestoreVerification.Baseline =
        MemoryRestoreVerification.Baseline.capture(MemoryRestoreVerification.Actual(
            FactStore(File(temp.root, "facts.json")), JSONObject(), emptyList(), emptyList(), null, before))

    @Test fun sealedBaselineRecoversAllPreviouslyPresentMissingDaysAndKeepsIncomingDay() {
        val original = stores()
        val destination = stores()
        original.usage.mergeDays(mapOf(day to value, day.plusDays(1) to value.copy(calls = 8)))
        val incoming = day.plusDays(2)
        destination.usage.mergeDays(mapOf(incoming to value.copy(calls = 2)))
        val file = File(temp.root, "sealed-restore-baseline")
        MemoryRestoreVerification.Baseline.write(file, baseline(original))
        assertTrue(MemoryCrypto.isSealed(file.readBytes()))
        val reopened = requireNotNull(MemoryRestoreVerification.Baseline.read(file))
        assertEquals(2, RestoreUsageRecovery.restoreMissing(reopened, destination.usage))
        assertEquals(value, destination.usage.recordedDay(day))
        assertEquals(value.copy(calls = 8), destination.usage.recordedDay(day.plusDays(1)))
        assertEquals(value.copy(calls = 2), destination.usage.recordedDay(incoming))
        assertEquals(0, RestoreUsageRecovery.restoreMissing(reopened, destination.usage))
    }

    @Test fun conflictingLocalDayOrForgedRecoveryCountsCannotRewriteAnything() {
        val original = stores()
        original.usage.mergeDays(mapOf(day to value, day.plusDays(1) to value))
        val destination = stores()
        destination.usage.mergeDays(mapOf(day to value.copy(calls = 100)))
        val b = baseline(original)
        assertTrue(runCatching { RestoreUsageRecovery.restoreMissing(b, destination.usage) }.isFailure)
        assertEquals(value.copy(calls = 100), destination.usage.recordedDay(day))
        assertEquals(null, destination.usage.recordedDay(day.plusDays(1)))
        val fresh = stores()
        b.o.getJSONObject(RestoreUsageRecovery.FIELD).getJSONObject(day.toString()).put("calls", 99)
        assertTrue(runCatching { RestoreUsageRecovery.restoreMissing(b, fresh.usage) }.isFailure)
        assertEquals(0, fresh.usage.exportDays().length())
    }

    @Test fun olderDigestOnlyBaselinesDoNotInventMissingUsage() {
        val original = stores()
        original.usage.mergeDays(mapOf(day to value))
        val b = baseline(original)
        b.o.remove(RestoreUsageRecovery.FIELD)
        val destination = stores()
        assertEquals(0, RestoreUsageRecovery.restoreMissing(b, destination.usage))
        assertEquals(null, destination.usage.recordedDay(day))
    }
}
