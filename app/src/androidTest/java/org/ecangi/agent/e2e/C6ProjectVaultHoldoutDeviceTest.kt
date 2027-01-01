package org.ecangi.agent.e2e

import android.database.sqlite.SQLiteDatabase
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.ecangi.agent.iaaa.deepmemory.SecureJson
import org.ecangi.agent.iaaa.deepmemory.SqliteVault
import org.ecangi.agent.iaaa.projects.ProjectStore
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

/** Exercises the same public merge path through the real SQLite Vault, with only synthetic data. */
@RunWith(AndroidJUnit4::class)
class C6ProjectVaultHoldoutDeviceTest {
    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext
    private data class Snapshot(val body: ByteArray, val prev: ByteArray?, val updated: Long)
    private data class Fixture(val root: File, val dbName: String, val vault: SqliteVault, val store: ProjectStore)

    private fun snapshot(f: Fixture, name: String): Snapshot =
        SQLiteDatabase.openDatabase(ctx.getDatabasePath(f.dbName).path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
            db.rawQuery("SELECT body, prev, updated FROM docs WHERE name = ?", arrayOf(name)).use { c ->
                assertTrue("Expected SQLite row: $name", c.moveToFirst())
                val row = Snapshot(c.getBlob(0), if (c.isNull(1)) null else c.getBlob(1), c.getLong(2))
                assertFalse(c.moveToNext())
                row
            }
        }

    private fun sameRow(expected: Snapshot, actual: Snapshot) {
        assertArrayEquals("Current sealed body changed", expected.body, actual.body)
        assertArrayEquals("Previous sealed body changed", expected.prev, actual.prev)
        assertEquals("SQLite updated timestamp changed", expected.updated, actual.updated)
    }

    private fun noLegacyPublication(f: Fixture) {
        assertFalse(File(f.root, "projects.json").exists())
        assertFalse(File(f.root, "projects.json.prev").exists())
    }

    private fun withVault(run: (Fixture) -> Unit) {
        val id = UUID.randomUUID().toString()
        val root = File(ctx.cacheDir, "c6-project-vault-$id").apply { mkdirs() }
        val dbName = "c6_project_$id.db"
        val original = SecureJson.vault
        val unavailable = SecureJson.unavailableRoot
        val authority = SecureJson.vaultAuthority
        val damaged = SecureJson.vaultDamaged
        val foreign = SecureJson.vaultForeign
        val unresolved = SecureJson.unresolved
        val acknowledged = SecureJson.acknowledgedAt
        val restoring = SecureJson.restoring
        val held = SecureJson.restoreHeld
        val writer = SecureJson.restoreWriter.get()
        val aside = SecureJson.setAside
        val recovered = SecureJson.recovered
        try {
            val vault = SqliteVault.open(ctx, dbName, root)
            SecureJson.vault = vault
            SecureJson.unavailableRoot = null
            SecureJson.vaultAuthority = true
            SecureJson.vaultDamaged = false
            SecureJson.vaultForeign = false
            SecureJson.unresolved = emptySet()
            SecureJson.acknowledgedAt = 0
            SecureJson.restoring = false
            SecureJson.restoreHeld = false
            SecureJson.restoreWriter.remove()
            SecureJson.setAside = null
            SecureJson.recovered = null
            val file = File(root, "projects.json")
            assertTrue(SecureJson.isRouted(file))
            val store = ProjectStore(file)
            val p = store.create("Synthetic customs depot", "Reconcile inventory", now = 10)
            assertNotNull(store.addEntry(p.id, "decision", "Keep the local tally", now = 11))
            store.setState(p.id, "Tally recorded", now = 20)
            store.setState(p.id, "Tally approved", now = 30)
            val other = File(root, "usage.json")
            SecureJson.write(other, """{"marker":"previous-unrelated"}""")
            SecureJson.write(other, """{"marker":"current-unrelated"}""")
            val fixture = Fixture(root, dbName, vault, store)
            assertArrayEquals(snapshot(fixture, "projects.json").body, SecureJson.storedBytes(file))
            assertNotNull(snapshot(fixture, "projects.json").prev)
            noLegacyPublication(fixture)
            run(fixture)
        } finally {
            SecureJson.vault = original
            SecureJson.unavailableRoot = unavailable
            SecureJson.vaultAuthority = authority
            SecureJson.vaultDamaged = damaged
            SecureJson.vaultForeign = foreign
            SecureJson.unresolved = unresolved
            SecureJson.acknowledgedAt = acknowledged
            SecureJson.restoring = restoring
            SecureJson.restoreHeld = held
            if (writer == null) SecureJson.restoreWriter.remove() else SecureJson.restoreWriter.set(writer)
            SecureJson.setAside = aside
            SecureJson.recovered = recovered
            ctx.deleteDatabase(dbName)
            root.deleteRecursively()
        }
    }

    private fun incoming(id: String, state: String, time: Long) = JSONObject()
        .put("id", id).put("name", "Synthetic import record").put("objective", "Count items")
        .put("state", state).put("updated", time).put("stage", "APPROVED").put("status", "ACTIVE")
        .put("entries", JSONArray()).put("history", JSONArray())

    private fun reject(batch: JSONArray) = withVault { f ->
        val projects = snapshot(f, "projects.json")
        val unrelated = snapshot(f, "usage.json")
        val names = f.vault.names()
        val kept = f.vault.asideRows().map { it.id }
        val logical = f.store.all()
        val attempt = runCatching { f.store.mergeFrom(batch) }
        sameRow(projects, snapshot(f, "projects.json"))
        sameRow(unrelated, snapshot(f, "usage.json"))
        assertEquals(names, f.vault.names())
        assertEquals(kept, f.vault.asideRows().map { it.id })
        assertTrue("Expected explicit damage rejection", attempt.exceptionOrNull() is SecureJson.Damaged)
        assertEquals(logical, ProjectStore(File(f.root, "projects.json")).all())
        assertNull(SecureJson.recovered)
        assertNull(SecureJson.setAside)
        noLegacyPublication(f)
    }

    @Test fun duplicateIdsLeaveVaultCurrentPreviousAndOtherRowsUnchanged() {
        reject(JSONArray().put(incoming("new-valid", "Counted", 41))
            .put(incoming("duplicate-remote", "Accepted", 42))
            .put(incoming("duplicate-remote", "Conflicting", 43)))
    }

    @Test fun wrongNestedTypeLeavesVaultCurrentPreviousAndOtherRowsUnchanged() {
        reject(JSONArray().put(incoming("new-valid", "Accepted", 41))
            .put(incoming("wrong-type", "Counted", 42).put("entries", JSONObject().put("missing", "decision"))))
    }

    @Test fun missingEntryIdLeavesVaultCurrentPreviousAndOtherRowsUnchanged() {
        reject(JSONArray().put(incoming("new-valid", "Accepted", 41))
            .put(incoming("invalid-nested", "Counted", 42).put("entries", JSONArray()
                .put(JSONObject().put("kind", "decision").put("text", "Missing entry identity")))))
    }

    @Test fun olderSnapshotKeepsVaultHistoryAndRepeatedMergeDoesNotWrite() = withVault { f ->
        val local = f.store.all().single()
        val before = snapshot(f, "projects.json")
        val unrelated = snapshot(f, "usage.json")
        val remote = incoming(local.id, "Older state", 15)
            .put("history", JSONArray().put(JSONObject().put("at", 12).put("state", "Remote tally"))
                .put(JSONObject().put("at", 20).put("state", "Tally recorded")))
            .put("entries", JSONArray().put(JSONObject().put("id", "remote-manifest")
                .put("kind", "decision").put("text", "Keep the remote manifest").put("at", 13)))
        val batch = JSONArray().put(remote)
        assertEquals(1, f.store.mergeFrom(batch))
        val merged = ProjectStore(File(f.root, "projects.json")).all().single()
        assertEquals(local.id, merged.id)
        assertEquals("Tally approved", merged.state)
        assertEquals(30L, merged.updated)
        assertEquals("both histories and superseded remote state are retained, without changing the current state",
            listOf(12L to "Remote tally", 15L to "Older state", 20L to "Tally recorded"), merged.history)
        assertEquals(setOf(local.entries.single().id, "remote-manifest"), merged.entries.map { it.id }.toSet())
        assertEquals(2, merged.entries.size)
        assertEquals("Keep the remote manifest", merged.entries.single { it.id == "remote-manifest" }.text)
        val after = snapshot(f, "projects.json")
        assertArrayEquals(before.body, after.prev)
        assertFalse(before.body.contentEquals(after.body))
        assertEquals(0, f.store.mergeFrom(batch))
        sameRow(after, snapshot(f, "projects.json"))
        sameRow(unrelated, snapshot(f, "usage.json"))
        assertEquals(merged, ProjectStore(File(f.root, "projects.json")).all().single())
        assertTrue(f.vault.asideRows().isEmpty())
        assertNull(SecureJson.recovered)
        assertNull(SecureJson.setAside)
        noLegacyPublication(f)
    }
}
