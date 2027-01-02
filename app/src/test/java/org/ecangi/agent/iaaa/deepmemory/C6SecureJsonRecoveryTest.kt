package org.ecangi.agent.iaaa.deepmemory

import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import javax.crypto.spec.SecretKeySpec

/** Synthetic local data only. Distinct primary and previous snapshots make silent rollback observable. */
class C6SecureJsonRecoveryTest {
    @get:Rule val tmp = TemporaryFolder()
    private val key = SecretKeySpec(ByteArray(32) { 46 }, "AES")
    private val older = """{"version":1,"value":"older-confirmed"}"""
    private val current = """{"version":2,"value":"current-confirmed"}"""
    private val next = """{"version":3,"value":"new-request"}"""
    private val file get() = File(tmp.root, "projects.json")
    private val prev get() = File(file.path + ".prev")
    private fun seal(text: String) = MemoryCrypto.seal(key, text.toByteArray())
    private fun corrupt() = seal(current).copyOf(20)
    private fun parsed(f: File): String? {
        var seen: String? = null
        SecureJson.read(f) { seen = JSONObject(it).getString("value") }
        return seen
    }
    private fun reset() {
        SecureJson.vault = null; SecureJson.unavailableRoot = null
        SecureJson.vaultAuthority = false; SecureJson.vaultDamaged = false; SecureJson.vaultForeign = false
        SecureJson.unresolved = emptySet(); SecureJson.acknowledgedAt = 0
        SecureJson.restoring = false; SecureJson.restoreHeld = false; SecureJson.restoreWriter.remove()
        SecureJson.recovered = null; SecureJson.setAside = null
    }
    @Before fun setup() { reset(); DeviceKey.override = { key } }
    @After fun cleanup() { reset(); DeviceKey.override = null; DeviceKey.resetForTests() }

    @Test fun healthyPrimaryReadDoesNotCreateOrRewriteFiles() {
        val primary = seal(current); file.writeBytes(primary)
        assertEquals("current-confirmed", parsed(file))
        assertArrayEquals(primary, file.readBytes())
        assertFalse(prev.exists()); assertNull(SecureJson.recovered); assertNull(SecureJson.setAside)
    }

    @Test fun healthyPrimaryWinsOverDifferentPreviousWithoutWriting() {
        val primary = seal(current); val previous = seal(older)
        file.writeBytes(primary); prev.writeBytes(previous)
        assertEquals("current-confirmed", parsed(file))
        assertArrayEquals(primary, file.readBytes()); assertArrayEquals(previous, prev.readBytes())
        assertNull(SecureJson.recovered); assertNull(SecureJson.setAside)
    }

    @Test fun damagedPrimaryReadReportsPreviousAndKeepsBothBytes() {
        val primary = corrupt(); val previous = seal(older)
        file.writeBytes(primary); prev.writeBytes(previous)
        assertEquals("older-confirmed", parsed(file))
        assertEquals(file.path, SecureJson.recovered)
        assertArrayEquals(primary, file.readBytes()); assertArrayEquals(previous, prev.readBytes())
    }

    private fun assertSafeDamagedWrite(primary: ByteArray) {
        val previous = seal(older); file.writeBytes(primary); prev.writeBytes(previous)
        val attempt = runCatching { SecureJson.write(file, next) }
        assertArrayEquals("last good previous bytes must survive", previous, prev.readBytes())
        if (attempt.isFailure) {
            assertTrue(attempt.exceptionOrNull() is SecureJson.Damaged)
            assertArrayEquals(primary, file.readBytes())
        } else {
            assertEquals(next, SecureJson.decode(file.readBytes()))
            assertTrue("write must report recovery or damage",
                SecureJson.recovered == file.path || SecureJson.setAside == file.name)
            assertTrue("damaged primary must be retained", tmp.root.listFiles()!!.any {
                it.name.startsWith(file.name + ".damaged-") && it.readBytes().contentEquals(primary)
            })
        }
    }

    @Test fun directWriteOverDamagedPrimaryMustRefuseOrReportRecovery() {
        assertSafeDamagedWrite(corrupt())
    }

    @Test fun sealedMalformedPrimaryCannotReplaceGoodPrevious() {
        assertSafeDamagedWrite(seal("{incomplete"))
    }

    @Test fun unrecoverableVaultRowRejectsUpdateAndPreservesHealthyRows() {
        val vault = InMemoryVault(tmp.root); SecureJson.vault = vault; SecureJson.vaultAuthority = true
        val bad = corrupt(); val badPrev = seal("{incomplete")
        val healthy = seal(current); val healthyPrev = seal(older)
        vault.docs["projects.json"] = EagleVault.Row(bad, badPrev)
        vault.docs["usage.json"] = EagleVault.Row(healthy, healthyPrev)
        assertThrows(SecureJson.Damaged::class.java) { SecureJson.write(file, next) }
        assertNull(vault.load("projects.json"))
        val kept = vault.asideRows().single { it.name == "projects.json" }
        assertArrayEquals(bad, vault.asideBody(kept.id))
        assertThrows(SecureJson.Damaged::class.java) { parsed(file) }
        val row = vault.load("usage.json")!!
        assertArrayEquals(healthy, row.body); assertArrayEquals(healthyPrev, row.prev)
        assertEquals("current-confirmed", parsed(File(tmp.root, "usage.json")))
    }

    @Test fun recoverableVaultRowReportsPreviousAndPreservesLastGood() {
        val vault = InMemoryVault(tmp.root); SecureJson.vault = vault; SecureJson.vaultAuthority = true
        val bad = seal("{incomplete"); val previous = seal(older)
        val healthy = seal(current)
        vault.docs["projects.json"] = EagleVault.Row(bad, previous)
        vault.docs["usage.json"] = EagleVault.Row(healthy, null)
        assertEquals("older-confirmed", parsed(file)); assertEquals("projects.json", SecureJson.recovered)
        SecureJson.recovered = null
        SecureJson.write(file, next)
        val row = vault.load("projects.json")!!
        assertEquals(next, SecureJson.decode(row.body)); assertArrayEquals(previous, row.prev)
        assertEquals("projects.json", SecureJson.recovered)
        assertArrayEquals(bad, vault.keptDamaged.single().second)
        assertArrayEquals(healthy, vault.load("usage.json")!!.body)
    }

    @Test fun unavailableAuthoritativeVaultNeverUsesLegacyPrevious() {
        val primary = seal(current); val previous = seal(older)
        file.writeBytes(primary); prev.writeBytes(previous)
        VaultState.write(tmp.root, VaultState(migrated = true, vaultId = "confirmed-test-authority"))
        assertEquals(VaultInstaller.Health.UNAVAILABLE,
            VaultInstaller.installWith(tmp.root) { error("synthetic open failure") })
        assertThrows(SecureJson.Damaged::class.java) { parsed(file) }
        assertThrows(SecureJson.Damaged::class.java) { SecureJson.write(file, next) }
        assertArrayEquals(primary, file.readBytes()); assertArrayEquals(previous, prev.readBytes())
        assertNull(SecureJson.recovered)
    }

    @Test fun replacedAuthoritativeVaultReportsLossAndNeverImportsPrevious() {
        val previous = seal(older); prev.writeBytes(previous)
        VaultState.write(tmp.root, VaultState(migrated = true, vaultId = "confirmed-test-authority"))
        val vault = InMemoryVault(tmp.root)
        assertEquals(VaultInstaller.Health.DAMAGED, VaultInstaller.installWith(tmp.root) {
            VaultInstaller.Opened(vault, true) })
        assertThrows(SecureJson.Damaged::class.java) { parsed(file) }
        assertThrows(SecureJson.Damaged::class.java) { SecureJson.write(file, next) }
        assertNull(vault.load("projects.json")); assertTrue(VaultState.read(tmp.root).damaged)
        assertTrue(tmp.root.listFiles()!!.any { it.name.startsWith("projects.json.prev") &&
            it.readBytes().contentEquals(previous) })
    }

    @Test fun migrationCannotSilentlyImportOlderPrevious() {
        val primary = corrupt(); val previous = seal(older)
        file.writeBytes(primary); prev.writeBytes(previous)
        val vault = InMemoryVault(tmp.root)
        val result = VaultMigration.migrate(vault)
        val row = vault.load("projects.json")
        if (row == null) {
            assertTrue("unresolved migration must be declared", "projects.json" in result.unresolved)
            assertArrayEquals(primary, file.readBytes()); assertArrayEquals(previous, prev.readBytes())
        } else {
            assertEquals(older, SecureJson.decode(row.body))
            assertTrue("migration must declare the older snapshot",
                SecureJson.recovered == file.path || SecureJson.recovered == "projects.json")
            assertTrue(tmp.root.listFiles()!!.any { it.name.startsWith("projects.json") &&
                it.readBytes().contentEquals(primary) })
            assertTrue(tmp.root.listFiles()!!.any { it.name.startsWith("projects.json.prev") &&
                it.readBytes().contentEquals(previous) })
        }
    }
}
