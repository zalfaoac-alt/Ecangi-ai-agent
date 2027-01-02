package org.ecangi.agent.iaaa.projects

import org.ecangi.agent.iaaa.deepmemory.DeviceKey
import org.ecangi.agent.iaaa.deepmemory.MemoryRestoreInput
import org.ecangi.agent.iaaa.deepmemory.SecureJson
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import javax.crypto.spec.SecretKeySpec

/** C6-AUD-01 follow-up: a project merge is not allowed to report a partial import as complete. */
class C6ProjectMergeIntegrityTest {
    @get:Rule val tmp = TemporaryFolder()
    @Before fun installKey() { DeviceKey.override = { SecretKeySpec(ByteArray(32) { 43 }, "AES") } }
    @After fun resetKey() { DeviceKey.override = null }

    private fun incoming() = JSONObject("""{"id":"remote-project","name":"Imported project","objective":"Synthetic objective","state":"Incoming state","stage":"DRAFT","status":"ACTIVE","updated":9,"entries":[{"id":"entry-remote","kind":"decision","text":"Incoming decision","at":8,"state":"PLANNED"}],"history":[{"at":3,"state":"Incoming earlier state"}]}""")
    private fun malformed() = JSONObject("""{"name":"Undecodable project","objective":"Synthetic data"}""")

    @Test fun mixedInvalidMergeRefusesWithoutChangingPrimaryOrPrevious() {
        val file = File(tmp.root, "projects.json")
        val store = ProjectStore(file)
        val local = store.create("Local project", "Synthetic objective", now = 1)
        assertNotNull(store.setState(local.id, "Local confirmed state", now = 2))
        val prev = File(file.path + ".prev")
        assertTrue(prev.isFile)
        val primaryBytes = file.readBytes()
        val previousBytes = prev.readBytes()
        val result = runCatching { store.mergeFrom(JSONArray().put(incoming()).put(malformed())) }
        assertArrayEquals("A mixed-validity import must not persist its readable subset", primaryBytes,
            file.readBytes())
        assertArrayEquals("Previous snapshot must survive the rejected merge", previousBytes, prev.readBytes())
        assertTrue("A rejected import must report damage, not a successful count",
            result.exceptionOrNull() is SecureJson.Damaged)
        assertEquals(listOf(local.id), ProjectStore(file).all().map { it.id })
    }

    @Test fun allInvalidMergeDoesNotReportSuccessfulNoOp() {
        val file = File(tmp.root, "projects.json")
        val store = ProjectStore(file)
        assertThrows(SecureJson.Damaged::class.java) { store.mergeFrom(JSONArray().put(malformed())) }
        assertFalse(file.exists())
        assertFalse(File(file.path + ".prev").exists())
    }

    @Test fun validMergePreservesLocalHistoryAndIsIdempotent() {
        val file = File(tmp.root, "projects.json")
        val store = ProjectStore(file)
        val local = store.create("Local project", "Synthetic objective", now = 1)
        store.setState(local.id, "Local earlier state", now = 2)
        store.setState(local.id, "Local confirmed state", now = 4)
        store.addEntry(local.id, "decision", "Local decision", now = 5)
        val rows = JSONArray().put(incoming().put("id", local.id))
        assertEquals(1, store.mergeFrom(rows))
        val merged = ProjectStore(file).all().single()
        assertEquals("Incoming state", merged.state)
        assertEquals(setOf("Local decision", "Incoming decision"), merged.entries.map { it.text }.toSet())
        assertEquals(setOf("Local earlier state", "Incoming earlier state", "Local confirmed state"),
            merged.history.map { it.second }.toSet())
        val bytes = file.readBytes()
        assertEquals(0, store.mergeFrom(rows))
        assertArrayEquals(bytes, file.readBytes())
    }

    @Test fun existingRestorePreflightRejectsTheSameMixedBackup() {
        val json = JSONObject().put("format", "eagle-memory")
            .put("projects", JSONArray().put(incoming()).put(malformed())).toString()
        assertThrows(IllegalArgumentException::class.java) { MemoryRestoreInput.parse(json) }
    }
}
