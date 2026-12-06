package org.ecangi.agent.e2e

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.ecangi.agent.cleanv2.ChatHistoryManager
import org.ecangi.agent.cleanv2.ChatSession
import org.ecangi.agent.cleanv2.components.ChatMessage
import org.ecangi.agent.iaaa.MemoryStore
import org.ecangi.agent.iaaa.SovereignMemory
import org.ecangi.agent.iaaa.deepmemory.DeviceKey
import org.ecangi.agent.iaaa.deepmemory.MemoryCrypto
import org.ecangi.agent.iaaa.deepmemory.SecureJson
import org.ecangi.agent.iaaa.deepmemory.SqliteVault
import org.ecangi.agent.iaaa.deepmemory.VaultMigration
import org.ecangi.agent.iaaa.deepmemory.VaultRouting
import org.ecangi.agent.iaaa.selfimprove.ImprovementProposals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

/** Memory unification step 3 on a real emulator: the real SQLite vault, the real Keystore key. Synthetic data only. */
@RunWith(AndroidJUnit4::class)
class EagleVaultDeviceTest {
    private val ctx: Context = InstrumentationRegistry.getInstrumentation().targetContext

    private fun dbFiles(name: String): List<File> = ctx.getDatabasePath(name).let { db ->
        listOf("", "-journal", "-wal", "-shm").map { File(db.path + it) }.filter { it.exists() }
    }

    private fun contains(haystack: ByteArray, needle: ByteArray): Boolean =
        (0..haystack.size - needle.size).any { i -> needle.indices.all { haystack[i + it] == needle[it] } }

    @Test fun theAppRunsOnTheVaultAndItsDatabaseHoldsNoReadableText() {
        assertTrue("installed at process start", SecureJson.vault is SqliteVault)
        assertTrue(DeviceKey.get() != null)
        val needle = "needle-" + UUID.randomUUID().toString().take(8)
        val decisions = ImprovementProposals.Decisions(File(ctx.filesDir, "improvement_decisions.json"))
        decisions.set(needle, ImprovementProposals.Status.LATER)
        assertEquals(ImprovementProposals.Status.LATER, decisions.all()[needle])
        val row = SecureJson.vault!!.load("improvement_decisions.json")!!
        assertTrue(MemoryCrypto.isSealed(row.body))
        assertFalse("no plain file beside the vault", File(ctx.filesDir, "improvement_decisions.json").exists())
        val files = dbFiles(VaultRouting.DATABASE)
        assertTrue(files.isNotEmpty())
        files.forEach { f ->
            val bytes = f.readBytes()
            assertFalse("${f.name} leaks text", contains(bytes, needle.toByteArray(Charsets.UTF_8)))
            assertFalse("${f.name} leaks text", contains(bytes, needle.toByteArray(Charsets.UTF_16LE)))
        }
    }

    private fun corruptCase(db: String, bytes: ByteArray) {
        val path = ctx.getDatabasePath(db).apply { parentFile?.mkdirs() }
        path.writeBytes(bytes)
        try {
            val vault = SqliteVault.open(ctx, db, File(ctx.cacheDir, "corrupt-root"))
            vault.store("usage.json", byteArrayOf(1, 2, 3))   // a fresh vault works
            assertTrue(vault.load("usage.json")!!.body.contentEquals(byteArrayOf(1, 2, 3)))
            val aside = path.parentFile!!.listFiles()!!.single { it.name.startsWith("$db.corrupt-") }
            assertTrue("the corrupt bytes are kept", aside.readBytes().contentEquals(bytes))
            assertEquals(VaultRouting.DATABASE, SecureJson.setAside)
            assertTrue("the installer learns that the database was replaced after damage", SqliteVault.consumeReplacedDamaged())
            assertFalse("read once", SqliteVault.consumeReplacedDamaged())
        } finally {
            SecureJson.setAside = null
            ctx.deleteDatabase(db)
            path.parentFile!!.listFiles()!!.filter { it.name.startsWith("$db.corrupt-") }.forEach { it.delete() }
        }
    }

    @Test fun aFileThatIsNotADatabaseIsMovedAsideNeverDeleted() =
        corruptCase("eagle_vault_corrupt_a.db", ("not a database " + UUID.randomUUID()).toByteArray().copyOf(4096))

    @Test fun aDatabaseCorruptInsideIsMovedAsideNeverDeleted() =
        corruptCase("eagle_vault_corrupt_b.db", "SQLite format 3\u0000".toByteArray(Charsets.US_ASCII) + ByteArray(8176) { (it * 31 + 7).toByte() })

    @Test fun chatHistoryIsSavedInTheVault() {
        val id = "vault-test-" + UUID.randomUUID()
        ChatHistoryManager.saveSessions(ctx, listOf(ChatSession(id, "vault test", listOf(ChatMessage("user", "hello vault", 1L)), System.currentTimeMillis())))
        assertTrue(SecureJson.vault!!.load("chat_sessions.json") != null)
        assertFalse(File(ctx.filesDir, "chat_sessions.json").exists())
        assertTrue(ChatHistoryManager.loadSessions(ctx).any { it.id == id })
    }

    @Test fun oldMemoryFilesMoveIntoARealVaultInOneStepAndAreKeptRenamed() {
        val app = SecureJson.vault
        val root = File(ctx.cacheDir, "vault-migration-" + UUID.randomUUID()).apply { mkdirs() }
        val db = "eagle_vault_migration_test.db"
        try {
            // Written the way the app did before the vault (root is not the app directory, so these are plain files).
            MemoryStore(File(root, "sovereign_memory.json")).save(listOf(SovereignMemory.Entry("1", "city", "Beirut", 1)))
            File(root, "usage.json").writeText("""{"2026-12-01":{"calls":1,"input":1,"cached":0,"output":1}}""")
            val vault = SqliteVault.open(ctx, db, root)
            assertEquals(setOf("sovereign_memory.json", "usage.json"), VaultMigration.run(vault))
            assertTrue(MemoryCrypto.isSealed(vault.load("usage.json")!!.body))
            assertFalse(File(root, "sovereign_memory.json").exists())
            assertEquals(2, root.listFiles()!!.count { ".migrated-" in it.name })
            SecureJson.vault = vault
            assertEquals("Beirut", MemoryStore(File(root, "sovereign_memory.json")).load().single().value)
            assertEquals(emptySet<String>(), VaultMigration.run(vault))
        } finally {
            SecureJson.vault = app
            ctx.deleteDatabase(db); root.deleteRecursively()
        }
    }
}
