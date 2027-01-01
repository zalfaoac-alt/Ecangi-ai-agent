package org.ecangi.agent.iaaa.deepmemory

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** VaultState and VaultInstaller (split from EagleVault.kt; the full authority cases are in VaultAuthorityTest). */
class VaultInstallerTest {
    private lateinit var root: File
    @Before fun setUp() { root = Files.createTempDirectory("vi").toFile() }
    @After fun tearDown() {
        SecureJson.vault = null; SecureJson.unavailableRoot = null; SecureJson.vaultDamaged = false;
            SecureJson.vaultAuthority = false
        SecureJson.acknowledgedAt = 0; SecureJson.unresolved = emptySet(); SecureJson.vaultForeign = false
        DeviceKey.override = null; root.deleteRecursively()
    }

    @Test fun theStateRoundTripsAndAnUnreadableOneNeverLowersProtection() {
        assertEquals(VaultState(), VaultState.read(root))
        VaultState.write(root, VaultState(migrated = true, damaged = true, acknowledgedAt = 7, vaultId = "id-1"))
        assertEquals(VaultState(true, true, 7, "id-1"), VaultState.read(root))
        File(root, VaultState.FILE).writeText("{broken")
        assertTrue(VaultState.read(root).migrated)
    }

    @Test fun beforeAnyMigrationAnUnopenableDatabaseLeavesTheFilesInCharge() {
        assertEquals(VaultInstaller.Health.FILES_ONLY, VaultInstaller.installWith(root) { error("cannot open") })
        assertEquals(null, SecureJson.unavailableRoot)
        VaultState.write(root, VaultState(migrated = true))
        assertEquals(VaultInstaller.Health.UNAVAILABLE, VaultInstaller.installWith(root) { error("cannot open") })
        assertEquals(root, SecureJson.unavailableRoot)
    }

    @Test fun oldFilesRenamedByAPastMigrationProveTheVaultIsTheAuthority() {
        assertFalse(VaultState.migrationEvidence(root))
        val routed = File(root, VaultRouting.ROUTED.first())
        routed.parentFile?.mkdirs()
        File(routed.parentFile, routed.name + ".migrated-1").writeText("x")
        assertTrue(VaultState.migrationEvidence(root))
        assertEquals(VaultInstaller.Health.UNAVAILABLE, VaultInstaller.installWith(root) { error("cannot open") })
    }
}
