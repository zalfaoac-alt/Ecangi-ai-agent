package org.ecangi.agent.iaaa.projects

import org.ecangi.agent.iaaa.deepmemory.DeviceKey
import org.ecangi.agent.iaaa.deepmemory.SecureJson
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import javax.crypto.spec.SecretKeySpec

/** New synthetic holdout fixtures, independent of the earlier merge regression fixtures. */
class C6ProjectMergeHoldoutTest {
    @get:Rule val tmp = TemporaryFolder()
    private val file get() = File(tmp.root, "projects.json")
    private val prev get() = File(file.path + ".prev")
    @Before fun key() { DeviceKey.override = { SecretKeySpec(ByteArray(32) { 83 }, "AES") } }
    @After fun cleanup() { DeviceKey.override = null }

    private fun row(id: String, state: String, updated: Long) = JSONObject()
        .put("id", id).put("name", "Synthetic depot").put("objective", "Inventory reconciliation")
        .put("state", state).put("updated", updated).put("stage", "APPROVED").put("status", "ACTIVE")
        .put("entries", JSONArray()).put("history", JSONArray())

    private fun populated(): ProjectStore {
        val store = ProjectStore(file)
        val p = store.create("Local depot", "Inventory reconciliation", now = 10)
        store.setState(p.id, "Count recorded", now = 20)
        store.setState(p.id, "Count approved", now = 30)
        return store
    }

    private fun rejected(batch: JSONArray) {
        val store = populated()
        val before = store.all()
        val primary = file.readBytes()
        val previous = prev.readBytes()
        val result = runCatching { store.mergeFrom(batch) }
        assertArrayEquals("Rejected batch must not modify primary", primary, file.readBytes())
        assertArrayEquals("Rejected batch must not modify previous", previous, prev.readBytes())
        assertTrue("Expected explicit damage rejection", result.exceptionOrNull() is SecureJson.Damaged)
        assertEquals(before, ProjectStore(file).all())
    }

    @Test fun duplicateIncomingProjectIdsRejectEntireBatch() {
        rejected(JSONArray().put(row("remote-unique", "Counted", 41))
            .put(row("remote-duplicate", "Approved", 42))
            .put(row("remote-duplicate", "Conflicting state", 43)))
    }

    @Test fun wrongNestedFieldTypeRejectsEntireBatch() {
        val invalid = row("remote-invalid", "Counted", 42).put("entries", JSONObject().put("lost", "decision"))
        rejected(JSONArray().put(row("remote-valid", "Approved", 41)).put(invalid))
    }

    @Test fun nestedUndecodableEntryRejectsEntireBatch() {
        val invalid = row("remote-invalid", "Counted", 42)
            .put("entries", JSONArray().put(JSONObject().put("kind", "decision").put("text", "Missing identifier")))
        rejected(JSONArray().put(row("remote-valid", "Approved", 41)).put(invalid))
    }

    @Test fun olderBackupPreservesCurrentStateAndMergesHistoryOnlyOnce() {
        val store = populated()
        val local = store.all().single()
        val older = row(local.id, "Older snapshot", 15).put("history", JSONArray()
            .put(JSONObject().put("at", 12).put("state", "Remote count"))
            .put(JSONObject().put("at", 20).put("state", "Count recorded")))
            .put("entries", JSONArray().put(JSONObject().put("id", "remote-decision")
                .put("kind", "decision").put("text", "Retain signed manifest").put("at", 13)))
        val batch = JSONArray().put(older)
        assertEquals(1, store.mergeFrom(batch))
        val merged = ProjectStore(file).all().single()
        assertEquals("Count approved", merged.state)
        assertEquals(30L, merged.updated)
        assertEquals(listOf(12L to "Remote count", 15L to "Older snapshot", 20L to "Count recorded"), merged.history)
        assertEquals("Retain signed manifest", merged.entries.single().text)
        val primary = file.readBytes()
        val previous = prev.readBytes()
        assertEquals(0, store.mergeFrom(batch))
        assertArrayEquals(primary, file.readBytes())
        assertArrayEquals(previous, prev.readBytes())
    }
}
