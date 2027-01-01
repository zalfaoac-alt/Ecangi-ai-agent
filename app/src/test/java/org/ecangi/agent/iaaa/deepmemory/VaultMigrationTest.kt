package org.ecangi.agent.iaaa.deepmemory

import org.ecangi.agent.iaaa.MemoryStore
import org.ecangi.agent.iaaa.SovereignMemory
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** Plan step 3: the one-time move of memory files into the vault. Synthetic files, test key. */
class VaultMigrationTest {
    private val key = javax.crypto.KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    private lateinit var root: File
    private lateinit var vault: InMemoryVault

    @Before fun setUp() {
        DeviceKey.override = { key }
        root = Files.createTempDirectory("migrate").toFile()
        vault = InMemoryVault(root)
    }

    @After fun tearDown() { SecureJson.vault = null; SecureJson.setAside = null; SecureJson.recovered = null;
        DeviceKey.override = null; root.deleteRecursively() }

    /** Writes the stores the way the app did before the vault existed. */
    private fun legacyStores() {
        MemoryStore(File(root, "sovereign_memory.json")).save(listOf(SovereignMemory.Entry("1", "city", "Beirut", 9)))
        SecureJson.write(File(root, "deepmemory/facts.json"), """{"version":3,"facts":[]}""")
        SecureJson.write(File(root, "deepmemory/facts.json"), """{"version":3,"facts":[{"x":1}]}""")   // leaves a .prev
        File(root, "usage.json").writeText("""{"2026-12-01":{"calls":2,"input":3,"cached":0,"output":4}}""")   // plain, as before
        // not routed
        File(root, "execution").mkdirs(); File(root, "execution/tasks.json").writeText("[]")
    }

    @Test fun everyReadableMemoryFileMovesInOneStepAndTheOldFilesAreRenamedNotDeleted() {
        legacyStores()
        val moved = VaultMigration.run(vault)
        assertEquals(setOf("sovereign_memory.json", "deepmemory/facts.json", "usage.json"), moved)
        vault.docs.values.forEach { assertTrue("sealed, including the formerly plain usage ledger",
            MemoryCrypto.isSealed(it.body)) }

        SecureJson.vault = vault
        assertEquals("Beirut", MemoryStore(File(root, "sovereign_memory.json")).load().single().value)
        assertEquals("""{"version":3,"facts":[{"x":1}]}""", SecureJson.text(File(root, "deepmemory/facts.json")))
        assertFalse(File(root, "deepmemory/facts.json").exists());
            assertFalse(File(root, "deepmemory/facts.json.prev").exists())
        assertEquals(2, File(root, "deepmemory").listFiles()!!.count { ".migrated-" in it.name })
        assertTrue("unrouted task state is left alone", File(root, "execution/tasks.json").isFile)
        assertEquals("a second run moves nothing", emptySet<String>(), VaultMigration.run(vault))
    }

    @Test fun withoutTheKeyNothingMovesAndTheOldFilesStillServe() {
        legacyStores()
        DeviceKey.override = { null }
        assertEquals(emptySet<String>(), VaultMigration.run(vault))
        assertTrue(vault.names().isEmpty()); assertTrue(File(root, "deepmemory/facts.json").isFile)
    }

    @Test fun aFailedTransactionLeavesEveryOldFileInPlace() {
        legacyStores()
        vault.failNextStoreAll = true
        assertTrue(runCatching { VaultMigration.run(vault) }.isFailure)
        assertTrue(vault.names().isEmpty())
        listOf("sovereign_memory.json", "deepmemory/facts.json", "deepmemory/facts.json.prev", "usage.json").forEach {
            assertTrue("$it must remain", File(root, it).isFile)
        }
        assertEquals(3, VaultMigration.run(vault).size)   // the next start completes it
    }

    @Test fun anUnreadableFileIsLeftForItsOwnRecoveryNeverEmptied() {
        File(root, "projects.json").writeText("{not json")
        assertEquals(emptySet<String>(), VaultMigration.run(vault))
        assertEquals("{not json", File(root, "projects.json").readText())
    }

    @Test fun anUnfinishedChatWritePrefersTheCompleteBackupCopy() {
        File(root, "chat_sessions.json").writeText("[partial")
        File(root, "chat_sessions.json.bak").writeText("""[{"id":"a","title":"t","messages":[]}]""")
        assertEquals(setOf("chat_sessions.json"), VaultMigration.run(vault))
        SecureJson.vault = vault
        assertEquals("""[{"id":"a","title":"t","messages":[]}]""", SecureJson.decode(vault.load("chat_sessions.json")!!.body))
    }
}
