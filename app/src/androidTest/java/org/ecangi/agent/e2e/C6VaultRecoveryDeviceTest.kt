package org.ecangi.agent.e2e

import android.database.sqlite.SQLiteDatabase
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.ecangi.agent.iaaa.deepmemory.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

/** Actual SQLite on an emulator, never the app's own database. All data is synthetic. */
@RunWith(AndroidJUnit4::class)
class C6VaultRecoveryDeviceTest {
    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext
    private val older = """{"value":"older-confirmed"}"""
    private val current = """{"value":"current-confirmed"}"""
    private val next = """{"value":"new-request"}"""
    private fun read(file: File): String? {
        var out: String? = null
        SecureJson.read(file) { out = JSONObject(it).getString("value") }
        return out
    }

    @Test fun corruptSqliteRowRefusesUpdateAndKeepsOtherRows() {
        val root = File(ctx.cacheDir, "c6-vault-" + UUID.randomUUID()).apply { mkdirs() }
        val dbName = "c6_row_" + UUID.randomUUID() + ".db"
        val original = SecureJson.vault
        val authority = SecureJson.vaultAuthority
        val damaged = SecureJson.vaultDamaged
        val unresolved = SecureJson.unresolved
        val acknowledged = SecureJson.acknowledgedAt
        val aside = SecureJson.setAside
        val recovered = SecureJson.recovered
        try {
            val vault = SqliteVault.open(ctx, dbName, root)
            val file = File(root, "projects.json")
            val healthy = File(root, "usage.json")
            SecureJson.vault = vault; SecureJson.vaultAuthority = true
            SecureJson.vaultDamaged = false; SecureJson.unresolved = emptySet(); SecureJson.acknowledgedAt = 0
            SecureJson.write(healthy, older); SecureJson.write(healthy, current)
            val good = vault.load("usage.json")!!
            val bad = SecureJson.encode(current).copyOf(20)
            val badPrevious = SecureJson.encode("{incomplete")
            vault.store("projects.json", badPrevious); vault.store("projects.json", bad)
            assertThrows(SecureJson.Damaged::class.java) { SecureJson.write(file, next) }
            assertThrows(SecureJson.Damaged::class.java) { read(file) }
            val kept = vault.asideRows().single { it.name == "projects.json" }
            assertArrayEquals(bad, vault.asideBody(kept.id))
            SQLiteDatabase.openDatabase(ctx.getDatabasePath(dbName).path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
                db.rawQuery("SELECT prev FROM aside WHERE id = ?", arrayOf(kept.id.toString())).use { c ->
                    assertTrue(c.moveToFirst()); assertArrayEquals(badPrevious, c.getBlob(0))
                }
            }
            val after = vault.load("usage.json")!!
            assertArrayEquals(good.body, after.body); assertArrayEquals(good.prev, after.prev)
            assertEquals("current-confirmed", read(healthy))
        } finally {
            SecureJson.vault = original; SecureJson.vaultAuthority = authority; SecureJson.vaultDamaged = damaged
            SecureJson.unresolved = unresolved; SecureJson.acknowledgedAt = acknowledged
            SecureJson.setAside = aside; SecureJson.recovered = recovered
            ctx.deleteDatabase(dbName); root.deleteRecursively()
        }
    }

    @Test fun corruptAuthoritativeSqliteDatabaseReportsLossAndKeepsOriginalBytes() {
        val root = File(ctx.cacheDir, "c6-db-" + UUID.randomUUID()).apply { mkdirs() }
        val dbName = "c6_corrupt_" + UUID.randomUUID() + ".db"
        val path = ctx.getDatabasePath(dbName).apply { parentFile!!.mkdirs() }
        val corrupt = ByteArray(4096) { (it % 251).toByte() }
        val file = File(root, "projects.json")
        val previous = SecureJson.encode(older)
        try {
            path.writeBytes(corrupt); File(file.path + ".prev").writeBytes(previous)
            VaultState.write(root, VaultState(migrated = true, vaultId = "prior-synthetic-authority"))
            SecureJson.vault = null; SecureJson.unavailableRoot = null
            assertEquals(VaultInstaller.Health.DAMAGED, VaultInstaller.installWith(root) {
                val vault = SqliteVault.open(ctx, dbName, root)
                VaultInstaller.Opened(vault, SqliteVault.consumeReplacedDamaged())
            })
            assertThrows(SecureJson.Damaged::class.java) { read(file) }
            assertThrows(SecureJson.Damaged::class.java) { SecureJson.write(file, next) }
            assertNull(SecureJson.vault!!.load("projects.json"))
            assertTrue(VaultState.read(root).damaged)
            val kept = path.parentFile!!.listFiles()!!.single { it.name.startsWith("$dbName.corrupt-") }
            assertArrayEquals(corrupt, kept.readBytes())
            assertTrue(root.listFiles()!!.any { it.name.startsWith("projects.json.prev") && it.readBytes().contentEquals(previous) })
        } finally {
            SecureJson.vault = null; SecureJson.unavailableRoot = null; SecureJson.unresolved = emptySet()
            SecureJson.vaultForeign = false; SecureJson.setAside = null; SecureJson.recovered = null
            VaultInstaller.install(ctx)
            ctx.deleteDatabase(dbName); path.parentFile!!.listFiles()!!.filter { it.name.startsWith("$dbName.corrupt-") }.forEach { it.delete() }
            root.deleteRecursively()
        }
    }
}
