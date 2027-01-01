package org.ecangi.agent.iaaa.deepmemory

import org.ecangi.agent.iaaa.MemoryStore
import org.ecangi.agent.iaaa.SovereignMemory
import org.ecangi.agent.iaaa.UsageLedger
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.time.LocalDate

/** C1 closure audit findings C1-AUD-04..06. Synthetic data, test key. The same cases run on real SQLite in
 * C1VaultDeviceTest. */
class C1ClosureTest {
    private val key = javax.crypto.KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    private lateinit var root: File
    private lateinit var vault: InMemoryVault
    private val day = LocalDate.parse("2026-12-01")
    private val beirut = """[{"id":"1","key":"city","value":"Beirut","timestamp":1}]"""

    @Before fun setUp() { DeviceKey.override = { key }; root = Files.createTempDirectory("c1c").toFile();
        vault = InMemoryVault(root) }

    @After fun tearDown() {
        SecureJson.vault = null; SecureJson.unavailableRoot = null; SecureJson.vaultDamaged = false;
            SecureJson.acknowledgedAt = 0
        SecureJson.vaultAuthority = false; SecureJson.unresolved = emptySet(); SecureJson.vaultForeign = false;
            SecureJson.restoring = false; SecureJson.setAside = null; SecureJson.recovered = null
        DeviceKey.override = null; root.deleteRecursively()
    }

    private fun f(name: String) = File(root, name)
    /** Reads as every store does: the record must parse, so a damaged body falls back to its previous version. */
    private fun parsed(file: File): String? { var out: String? = null;
        SecureJson.read(file) { out = org.json.JSONObject(it).toString() }; return out }

    private fun damaged(block: () -> Any?) = runCatching(block).exceptionOrNull() is SecureJson.Damaged
    private fun restart(db: EagleVault): VaultInstaller.Health {
        SecureJson.vault = null; SecureJson.vaultDamaged = false; SecureJson.vaultAuthority = false;
            SecureJson.acknowledgedAt = 0
        return VaultInstaller.installWith(root) { VaultInstaller.Opened(db, false) }
    }

    /** C1-AUD-04: an untrusted database is never read, even where it holds valid, decryptable records. */
    @Test fun aForeignDatabaseWithValidRecordsIsNeverReadOrWritten() {
        assertEquals(VaultInstaller.Health.OK, restart(vault))
        MemoryStore(f("sovereign_memory.json")).save(listOf(SovereignMemory.Entry("1", "city", "Beirut", 1)))
        val paris = SecureJson.encode("""[{"id":"9","key":"city","value":"Paris","timestamp":9}]""")
        val facts = SecureJson.encode("""{"version":2,"facts":[{"id":"f","text":"foreign fact","kind":"FACT","source":"chat","time":1}]}""")
        val foreign = InMemoryVault(root).apply {
            docs["sovereign_memory.json"] = EagleVault.Row(paris, null)
            docs["deepmemory/facts.json"] = EagleVault.Row(facts, null)
            docs[VaultRouting.IDENTITY] = EagleVault.Row("another-phone".toByteArray(), null)
        }
        assertEquals(VaultInstaller.Health.DAMAGED, restart(foreign))
        val notes = f("sovereign_memory.json")
        assertTrue(damaged { MemoryStore(notes).load() })
        assertTrue(damaged { MemoryStore(notes).loadActiveForBackup() })
        assertTrue(damaged { SecureJson.storedBytes(notes) })
        assertTrue(damaged { SecureJson.read(notes) { } })
        assertTrue(SecureJson.exists(notes))
        assertTrue(damaged { SecureJson.write(notes, "[]") })
        assertTrue("foreign facts never shown", FactStore(f("deepmemory/facts.json")).all().isEmpty())
        assertNull(FactStore(f("deepmemory/facts.json")).add("new", FactStore.Kind.FACT))
        assertTrue(damaged { MemoryRestoreDestination.verify(root) })
        assertTrue("foreign record untouched", foreign.load("sovereign_memory.json")!!.body.contentEquals(paris))
        // The real database back: still reported until the owner decides; then it is read again.
        assertEquals(VaultInstaller.Health.DAMAGED, restart(vault))
        assertTrue(damaged { MemoryStore(notes).load() })
        VaultInstaller.acceptFreshStart()
        assertEquals("Beirut", MemoryStore(notes).load().single().value)
    }

    /** C1-AUD-05: an unreadable old record never becomes a silently absent record of the new authority. */
    @Test fun anUnreadableOldRecordKeepsTheMigrationOpenAcrossRestarts() {
        f("sovereign_memory.json").writeText(beirut)
        f("usage.json").writeText("{broken")
        assertEquals(VaultInstaller.Health.OK, restart(vault))
        assertFalse("migration is not complete", VaultState.read(root).migrated)
        assertNotNull(vault.load("sovereign_memory.json")); assertNull(vault.load("usage.json"))
        assertEquals("{broken", f("usage.json").readText())
        assertTrue(damaged { SecureJson.read(f("usage.json")) { } })
        assertTrue(damaged { SecureJson.write(f("usage.json"), "{}") })
        assertNull(UsageLedger(f("usage.json")).day(day))
        assertTrue(damaged { UsageLedger(f("usage.json")).add(day, UsageLedger.Day(1, 1, 0, 1)) })
        assertEquals("{broken", f("usage.json").readText())
        assertTrue(SecureJson.recordsAwaitingOwner().contains("usage.json"))
        assertEquals("Beirut", MemoryStore(f("sovereign_memory.json")).load().single().value)
        // Restart: still open, still nothing guessed.
        assertEquals(VaultInstaller.Health.OK, restart(vault))
        assertFalse(VaultState.read(root).migrated); assertNull(vault.load("usage.json"))
        // The file is repaired: the next start completes the migration with it.
        f("usage.json").writeText("""{"2026-12-01":{"calls":7,"input":0,"cached":0,"output":0}}""")
        assertEquals(VaultInstaller.Health.OK, restart(vault))
        assertTrue(VaultState.read(root).migrated)
        assertEquals(7L, UsageLedger(f("usage.json")).day(day)!!.calls)
        assertFalse(f("usage.json").exists())
    }

    /** C1-AUD-05: the owner may give up the unreadable record; it is kept, never deleted, and the migration completes.
     * */
    @Test fun theOwnerCanGiveUpAnUnreadableOldRecordWhichIsKept() {
        f("sovereign_memory.json").writeText(beirut)
        f("usage.json").writeText("{broken")
        restart(vault)
        assertFalse(VaultState.read(root).migrated)
        VaultInstaller.acceptFreshStart()
        assertFalse(f("usage.json").exists())
        assertEquals(1, root.listFiles()!!.count { it.name.startsWith("usage.json.unreadable-") })
        assertEquals(VaultInstaller.Health.OK, restart(vault))
        assertTrue(VaultState.read(root).migrated)
        assertNull(UsageLedger(f("usage.json")).day(day))
    }

    /** Partial migration (the transaction failed) and an unavailable key: nothing is marked complete; a restart
     * completes it. */
    @Test fun aFailedOrDeferredMigrationIsNeverMarkedCompleteAndARestartCompletesIt() {
        f("sovereign_memory.json").writeText(beirut)
        f("usage.json").writeText("""{"2026-12-01":{"calls":2,"input":0,"cached":0,"output":0}}""")
        vault.failNextStoreAll = true
        restart(vault)
        assertFalse(VaultState.read(root).migrated); assertTrue(f("usage.json").exists());
            assertNull(vault.load("usage.json"))
        DeviceKey.override = { null }
        restart(vault)
        assertFalse(VaultState.read(root).migrated); assertTrue(f("usage.json").exists())
        DeviceKey.override = { key }
        assertEquals(VaultInstaller.Health.OK, restart(vault))
        assertTrue(VaultState.read(root).migrated)
        assertEquals(2L, UsageLedger(f("usage.json")).day(day)!!.calls)
        assertEquals("Beirut", MemoryStore(f("sovereign_memory.json")).load().single().value)
    }

    /** C1-AUD-06: writing over a damaged record whose previous version is good keeps that good version. */
    @Test fun aWriteOverARecoveredRecordKeepsTheLastGoodVersion() {
        restart(vault)
        val facts = f("deepmemory/facts.json")
        SecureJson.write(facts, """{"v":1}"""); SecureJson.write(facts, """{"v":2}""")
        val v1 = vault.load("deepmemory/facts.json")!!.prev!!
        vault.docs["deepmemory/facts.json"] = EagleVault.Row(MemoryCrypto.seal(key, "{broken".toByteArray()), v1)
        assertEquals("""{"v":1}""", parsed(facts))                      // recovery from the previous version
        SecureJson.write(facts, """{"v":3}""")
        var row = vault.load("deepmemory/facts.json")!!
        assertEquals("""{"v":3}""", SecureJson.decode(row.body))
        assertEquals("the last good version is kept, not the damaged body", """{"v":1}""", SecureJson.decode(row.prev!!))
        assertEquals("the damaged body is kept aside, not deleted", 1, vault.keptDamaged.size)
        SecureJson.write(facts, """{"v":4}""")                                  // an ordinary replacement afterwards
        row = vault.load("deepmemory/facts.json")!!
        assertEquals("""{"v":3}""", SecureJson.decode(row.prev!!))
        vault.docs["deepmemory/facts.json"] = EagleVault.Row(byteArrayOf(9, 9, 9), row.prev)   // damaged again later
        assertEquals("""{"v":3}""", parsed(facts))
    }

    private fun foreignPhone() = InMemoryVault(root).apply {
        docs["sovereign_memory.json"] = EagleVault.Row(SecureJson.encode("""[{"id":"9","key":"city","value":"Paris","timestamp":9}]"""), null)
        docs["usage.json"] = EagleVault.Row(SecureJson.encode("""{"2026-12-01":{"calls":55,"input":0,"cached":0,"output":0}}"""), null)
        docs[VaultRouting.IDENTITY] = EagleVault.Row("another-phone".toByteArray(), null)
    }

    /** Final C1 check: "start afresh" on a foreign database starts empty; it never adopts that database's records. */
    @Test fun startingAfreshOnAForeignDatabaseNeverAdoptsItsRecords() {
        assertEquals(VaultInstaller.Health.OK, restart(vault))
        MemoryStore(f("sovereign_memory.json")).save(listOf(SovereignMemory.Entry("1", "city", "Beirut", 1)))
        val foreign = foreignPhone()
        assertEquals(VaultInstaller.Health.DAMAGED, restart(foreign))
        VaultInstaller.acceptFreshStart()
        assertTrue("Paris is not this phone's memory", MemoryStore(f("sovereign_memory.json")).load().isEmpty())
        assertNull(UsageLedger(f("usage.json")).day(day))
        assertNotNull("kept, never deleted", foreign.lastAsideAt("sovereign_memory.json"))
        assertNotNull(foreign.lastAsideAt("usage.json"))
        assertEquals(VaultInstaller.Health.OK, restart(foreign))
        assertTrue("still not adopted after a restart", MemoryStore(f("sovereign_memory.json")).load().isEmpty())
        assertNull(UsageLedger(f("usage.json")).day(day))
    }

    /** Final C1 check: a restore into a foreign database never merges that database's records, even after a failed
     * attempt. */
    @Test fun aRestoreIntoAForeignDatabaseNeverMergesItsRecords() {
        assertEquals(VaultInstaller.Health.OK, restart(vault))
        val foreign = foreignPhone()
        assertEquals(VaultInstaller.Health.DAMAGED, restart(foreign))
        val notes = f("sovereign_memory.json")
        // A restore merges the backup into what is already here (as MemoryBackup does).
        fun restoreBeirut(fail: Boolean) = VaultInstaller.underOwnerRestore {
            MemoryRestoreDestination.verify(root)
            val here = MemoryStore(notes).load()
            if (fail) error("stage failed")
            MemoryStore(notes).save(here + SovereignMemory.Entry("1", "city", "Beirut", 1))
        }
        assertTrue(runCatching { restoreBeirut(fail = true) }.isFailure)
        assertEquals(VaultInstaller.Health.DAMAGED, restart(foreign))
        assertTrue(damaged { MemoryStore(notes).load() })
        restoreBeirut(fail = false)
        assertEquals(listOf("Beirut"), MemoryStore(notes).load().map { it.value })
        assertNull(UsageLedger(f("usage.json")).day(day))
        assertEquals(VaultInstaller.Health.OK, restart(foreign))
        assertEquals(listOf("Beirut"), MemoryStore(notes).load().map { it.value })
    }
}
