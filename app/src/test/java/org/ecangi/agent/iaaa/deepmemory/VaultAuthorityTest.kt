package org.ecangi.agent.iaaa.deepmemory

import org.ecangi.agent.iaaa.MemoryStore
import org.ecangi.agent.iaaa.SovereignMemory
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * Phase 1 of the GPT directive (art. 5): one memory authority. After migration the old files are never used again;
 * a database that cannot open or was replaced after damage is reported, never answered as an empty memory.
 * Synthetic data and a test key only.
 */
class VaultAuthorityTest {
    private val key = javax.crypto.KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    private lateinit var root: File

    @Before fun setUp() { DeviceKey.override = { key }; root = Files.createTempDirectory("authority").toFile() }

    @After fun tearDown() {
        SecureJson.vault = null; SecureJson.unavailableRoot = null; SecureJson.vaultAuthority = false;
            SecureJson.unresolved = emptySet(); SecureJson.vaultForeign = false; SecureJson.restoring = false;
            SecureJson.vaultDamaged = false
        SecureJson.acknowledgedAt = 0; SecureJson.setAside = null; DeviceKey.override = null; root.deleteRecursively()
    }

    private fun opened(v: EagleVault = InMemoryVault(root), replaced: Boolean = false) =
        VaultInstaller.Opened(v, replaced)
    private fun reset() { SecureJson.vault = null; SecureJson.unavailableRoot = null; SecureJson.vaultAuthority = false;
        SecureJson.unresolved = emptySet(); SecureJson.vaultForeign = false; SecureJson.restoring = false;
        SecureJson.vaultDamaged = false; SecureJson.acknowledgedAt = 0 }
    private val notes get() = File(root, "sovereign_memory.json")

    @Test fun aFirstStartMigratesAndRecordsTheVaultAsTheAuthority() {
        notes.writeText("""[{"id":"1","key":"city","value":"Beirut","timestamp":1}]""")
        assertEquals(VaultInstaller.Health.OK, VaultInstaller.installWith(root) { opened() })
        assertTrue(VaultState.read(root).migrated)
        assertEquals("Beirut", MemoryStore(notes).load().single().value)
        assertFalse(notes.exists())
    }

    @Test fun afterMigrationAnUnopenableDatabaseIsReportedAndOldFilesAreNeverUsed() {
        VaultState.write(root, VaultState(migrated = true))
        notes.writeText("""[{"id":"x","key":"stale","value":"old copy","timestamp":1}]""")   // a stray old file
        assertEquals(VaultInstaller.Health.UNAVAILABLE, VaultInstaller.installWith(root) { error("disk") })
        assertTrue(runCatching { MemoryStore(notes).load() }.exceptionOrNull() is SecureJson.Damaged)
        assertTrue(runCatching { SecureJson.write(notes, "[]") }.exceptionOrNull() is SecureJson.Damaged)
        assertTrue("the stray file is untouched", notes.readText().contains("old copy"))
        assertTrue("a file outside memory still works",
            runCatching { SecureJson.write(File(root, "other.json"), "{}") }.isSuccess)
    }

    @Test fun renamedOldFilesProveAMigrationEvenWithoutTheStateFile() {
        File(root, "usage.json.migrated-1").writeText("{}")
        assertEquals(VaultInstaller.Health.UNAVAILABLE, VaultInstaller.installWith(root) { error("disk") })
    }

    @Test fun beforeAnyMigrationTheFilesStayTheAuthorityWhenTheDatabaseCannotOpen() {
        notes.writeText("""[{"id":"1","key":"city","value":"Beirut","timestamp":1}]""")
        assertEquals(VaultInstaller.Health.FILES_ONLY, VaultInstaller.installWith(root) { error("disk") })
        assertEquals("Beirut", MemoryStore(notes).load().single().value)
    }

    @Test fun aReplacedDamagedDatabaseIsNotAnEmptyMemoryUntilTheOwnerDecides() {
        VaultState.write(root, VaultState(migrated = true))
        val db = InMemoryVault(root)                     // the fresh database that replaced the damaged one
        assertEquals(VaultInstaller.Health.DAMAGED, VaultInstaller.installWith(root) { opened(db, replaced = true) })
        assertTrue(runCatching { MemoryStore(notes).load() }.exceptionOrNull() is SecureJson.Damaged)
        // The state survives a restart.
        reset()
        assertEquals(VaultInstaller.Health.DAMAGED, VaultInstaller.installWith(root) { opened(db) })
        assertTrue(runCatching { MemoryStore(notes).load() }.exceptionOrNull() is SecureJson.Damaged)
        VaultInstaller.acceptFreshStart()
        assertTrue(MemoryStore(notes).load().isEmpty())
        reset()
        assertEquals(VaultInstaller.Health.OK, VaultInstaller.installWith(root) { opened(db) })
        assertTrue(MemoryStore(notes).load().isEmpty())
        // C1-AUD-02: that accepted database is now the authority; losing it again is reported again.
        reset()
        assertEquals(VaultInstaller.Health.DAMAGED, VaultInstaller.installWith(root) { opened() })
    }

    @Test fun aDamagedRecordBlocksOnlyUntilTheOwnerDecides() {
        val vault = InMemoryVault(root)
        VaultInstaller.installWith(root) { opened(vault) }
        MemoryStore(notes).save(listOf(SovereignMemory.Entry("1", "k", "v", 1)))
        vault.docs["sovereign_memory.json"] = EagleVault.Row(byteArrayOf(9, 9, 9, 9, 9), null)
        assertTrue(runCatching { MemoryStore(notes).load() }.exceptionOrNull() is SecureJson.Damaged)
        assertTrue(runCatching { MemoryStore(notes).load() }.exceptionOrNull() is SecureJson.Damaged)
        assertEquals(listOf("sovereign_memory.json"), SecureJson.recordsAwaitingOwner())
        VaultInstaller.acceptFreshStart(System.currentTimeMillis() + 1)
        assertTrue(MemoryStore(notes).load().isEmpty())
        assertTrue(SecureJson.recordsAwaitingOwner().isEmpty())
    }

    @Test fun oldFilesLeftBesideACommittedRecordAreRetiredOrKeptAsAConflict() {
        val vault = InMemoryVault(root)
        SecureJson.vault = vault
        val same = """[{"id":"1","key":"a","value":"same","timestamp":1}]"""
        vault.storeAll(mapOf("sovereign_memory.json" to SecureJson.encode(same),
            "usage.json" to SecureJson.encode("{}")))
        notes.writeText(same)                                                   // stopped before the rename
        File(root, "usage.json").writeText("""{"2026-12-01":{"calls":9}}""")     // changed afterwards
        VaultMigration.run(vault)
        assertFalse(notes.exists()); assertFalse(File(root, "usage.json").exists())
        val conflict = root.listFiles()!!.single { it.name.startsWith("usage.json.conflict-") }
        assertTrue("kept, sealed", MemoryCrypto.isSealed(conflict.readBytes()))
        assertTrue(SecureJson.decode(conflict.readBytes()).contains("\"calls\":9"))
        assertEquals("{}", SecureJson.decode(vault.load("usage.json")!!.body))
        assertEquals("usage.json", SecureJson.setAside)
    }

    @Test fun keptOldCopiesAreSealedNotLeftInPlainText() {
        val vault = InMemoryVault(root); SecureJson.vault = vault
        notes.writeText("""[{"id":"1","key":"pin","value":"plain secret text","timestamp":1}]""")
        File(root, "usage.json.migrated-5").writeText("plain copy from an earlier version")
        VaultMigration.run(vault); VaultMigration.sealRetired(root)
        root.walk().filter { it.isFile && (".migrated-" in it.name) }.forEach { f ->
            assertTrue("${f.name} is sealed", MemoryCrypto.isSealed(f.readBytes()))
            assertFalse(String(f.readBytes(), Charsets.ISO_8859_1).contains("plain"))
        }
    }

    @Test fun aDamagedStateFileNeverLowersProtection() {
        File(root, VaultState.FILE).writeText("{not json")
        assertTrue(VaultState.read(root).migrated)
        assertNull(SecureJson.unavailableRoot)
    }
}
