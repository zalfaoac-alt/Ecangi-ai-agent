package org.ecangi.agent.iaaa.deepmemory

import org.ecangi.agent.iaaa.UsageLedger
import org.json.JSONObject
import org.junit.*
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.LocalDate
import java.time.ZoneOffset
import javax.crypto.spec.SecretKeySpec
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** Synthetic software keys and fake vault contract only; no owner data or real Keystore. */
class VaultUsageFaultWitnessTest {
    @get:Rule val tmp = TemporaryFolder()
    private val key = SecretKeySpec(ByteArray(32){71},"AES")
    private val alternate = SecretKeySpec(ByteArray(32){72},"AES")
    private lateinit var vault: InMemoryVault
    private lateinit var file: File
    private lateinit var ledger: UsageLedger
    private val day=LocalDate.parse("2026-12-09")
    private val earlier=day.minusDays(1)
    private val valid=UsageLedger.Day(1,10,4,5)

    private fun reset() {
        SecureJson.vault=null; SecureJson.unavailableRoot=null; SecureJson.vaultAuthority=false
        SecureJson.vaultDamaged=false; SecureJson.vaultForeign=false; SecureJson.unresolved=emptySet()
        SecureJson.acknowledgedAt=0; SecureJson.restoring=false; SecureJson.restoreHeld=false
        SecureJson.restoreWriter.remove(); SecureJson.recovered=null; SecureJson.setAside=null
    }
    @Before fun setup() {
        reset(); DeviceKey.resetForTests(); DeviceKey.override={key}
        vault=InMemoryVault(tmp.root); SecureJson.vault=vault; SecureJson.vaultAuthority=true
        file=File(tmp.root,"usage.json"); ledger=UsageLedger(file)
    }
    @After fun cleanup() { reset();DeviceKey.override=null;DeviceKey.resetForTests() }
    private fun measure()=UsageLedger(file).measuredPeriod(day,ZoneOffset.UTC)
    private fun raw(row: String)=MemoryCrypto.seal(key,row.toByteArray())
    private fun dayRow(d: UsageLedger.Day)=JSONObject().put("calls",d.calls).put("input",d.input)
        .put("cached",d.cached).put("output",d.output)
    private fun seed(vararg pairs: Pair<LocalDate,UsageLedger.Day>) {
        val obj=JSONObject();pairs.forEach { (d,v)->obj.put(d.toString(),dayRow(v)) }
        SecureJson.write(file,obj.toString())
    }

    @Test fun temporaryMissingKeyDoesNotConvertUsageIntoMeasuredZeroOrMoveRow() {
        seed(day to valid);val bytes=vault.load("usage.json")!!.body
        DeviceKey.override={null}
        val (today,monthly)=measure()
        assertFalse(today.complete);assertTrue(monthly.partial);assertArrayEquals(bytes,vault.load("usage.json")!!.body)
        assertNull(vault.lastAsideAt("usage.json"))
    }
    @Test fun encryptedBackupRefusesUnavailableKeyInsteadOfExportingEmptyUsage() {
        seed(day to valid);val bytes=vault.load("usage.json")!!.body
        DeviceKey.override={null}
        assertTrue(runCatching{ledger.exportDays()}.isFailure)
        assertArrayEquals(bytes,vault.load("usage.json")!!.body)
    }
    @Test fun availabilityRecoveryKeepsExactUsageWithoutAcknowledgingLoss() {
        seed(day to valid);DeviceKey.override={null};assertFalse(measure().first.complete)
        DeviceKey.override={key}
        val (today,monthly)=measure();assertTrue(today.complete);assertEquals(valid,today.day)
        assertEquals(valid,monthly);assertNull(vault.lastAsideAt("usage.json"))
    }
    @Test fun alternateFixtureKeyCrossThreadQuarantinesButPreservesCiphertextDiagnostic() {
        // This proves an artificial process-wide key override can cause the observed metadata transition,
        // NOT that the production Keystore does this or that this was the original full-suite caller.
        seed(day to valid);val bytes=vault.load("usage.json")!!.body
        val worker=Executors.newSingleThreadExecutor()
        try {
            DeviceKey.override={alternate}
            val observed=worker.submit<Pair<UsageLedger.Measured,UsageLedger.Day>>{measure()}.get(5,TimeUnit.SECONDS)
            assertFalse(observed.first.complete);assertTrue(observed.second.partial)
            assertNull(vault.load("usage.json"))
            val kept=vault.asideRows().single { it.name=="usage.json" }
            assertArrayEquals(bytes,vault.asideBody(kept.id))
            DeviceKey.override={key}
            assertFalse(measure().first.complete)
            assertTrue(SecureJson.recordsAwaitingOwner().contains("usage.json"))
        } finally {DeviceKey.override={key};worker.shutdownNow()}
    }
    @Test fun corruptedLatestWithOlderValidSnapshotMustNotCertifyFullDay() {
        seed(day to valid)
        val old=vault.load("usage.json")!!.body
        seed(day to valid.copy(calls=2,input=20,cached=8,output=10))
        val body=vault.load("usage.json")!!.body
        vault.docs["usage.json"]=EagleVault.Row(body.copyOf(20),old)
        val (today,monthly)=measure()
        assertEquals(valid,today.day)
        assertEquals("usage.json",SecureJson.recovered)
        assertFalse("Recovered previous count is not a complete current day",today.complete)
        assertTrue(monthly.partial)
    }
    @Test fun priorInvalidCacheCountCannotBeHiddenByHealthyCurrentDay() {
        seed(earlier to UsageLedger.Day(1,2,5,1), day to valid)
        val (today,monthly)=measure()
        assertTrue(today.complete)
        // Aggregate 9 cached <=12 input hides the invalid previous day unless each daily row is validated.
        assertTrue("Monthly total includes an invalid prior day",monthly.partial)
    }
    @Test fun invalidCurrentDayIsMarkedPartialWithoutErasingOriginalBytes() {
        seed(day to UsageLedger.Day(1,2,5,1))
        val bytes=vault.load("usage.json")!!.body
        val (today,monthly)=measure();assertFalse(today.complete);assertTrue(monthly.partial)
        assertArrayEquals(bytes,vault.load("usage.json")!!.body)
    }
    @Test fun malformedSealedUsageIsPreservedAsideAndNotCountedAsComplete() {
        val bad=raw("{incomplete")
        vault.docs["usage.json"]=EagleVault.Row(bad,null)
        val (today,monthly)=measure();assertFalse(today.complete);assertTrue(monthly.partial)
        val kept=vault.asideRows().single { it.name=="usage.json" }
        assertArrayEquals(bad,vault.asideBody(kept.id))
    }
    @Test fun separateValidDaysYieldExactSumAndNoUncertainty() {
        seed(earlier to UsageLedger.Day(2,20,1,3),day to valid)
        val (today,monthly)=measure()
        assertTrue(today.complete);assertEquals(valid,today.day)
        assertEquals(UsageLedger.Day(3,30,5,8),monthly)
    }
    @Test fun malformedPriorDayMarksMonthPartialButKeepsHealthyToday() {
        val obj=JSONObject().put(earlier.toString(),JSONObject().put("calls",-1))
            .put(day.toString(),dayRow(valid))
        SecureJson.write(file,obj.toString())
        val (today,monthly)=measure();assertTrue(today.complete);assertEquals(valid,today.day);assertTrue(
            monthly.partial)
        assertNotNull(vault.load("usage.json"))
    }
}
