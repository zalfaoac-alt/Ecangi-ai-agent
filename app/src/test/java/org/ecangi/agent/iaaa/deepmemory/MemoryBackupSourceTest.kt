package org.ecangi.agent.iaaa.deepmemory

import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.SovereignMemory
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import javax.crypto.spec.SecretKeySpec

class MemoryBackupSourceTest {
    @get:Rule val temporary = TemporaryFolder()
    private val salt = ByteArray(16) { 5 }
    private val key = SecretKeySpec(ByteArray(32) { 9 }, "AES")
    private val explicit = SovereignMemory.Snapshot(emptyList(), emptyList())
    private val slots = mutableMapOf<String, ByteArray>()

    @After fun resetKey() { DeviceKey.override = null; DeviceKey.resetForTests() }

    private fun source(path: String, json: String) = File(temporary.root, path).apply {
        check(parentFile!!.isDirectory || parentFile!!.mkdirs())
        writeBytes(SecureJson.encode(json))
    }

    private suspend fun backup(time: Long, legacy: Boolean = false, picker: (String) -> Boolean = {
        MemoryBackupSlots.save(key, salt, it, slots::get) { n, b -> slots[n] = b }
    }) = MemoryBackup.publishLocalSnapshot(temporary.root, legacy, time, { explicit }, picker)

    @Test fun twoAutomaticExportsWithBothLocalCopiesDamagedKeepBothGoodBackupSlotsUntouched() = runBlocking {
        DeviceKey.override = { key }
        val main = source("deepmemory/facts.json", """[{"id":"one","text":"first"}]""")
        assertTrue(backup(1))
        main.writeBytes(SecureJson.encode("""[{"id":"two","text":"second"}]"""))
        assertTrue(backup(2))
        val previous = source("deepmemory/facts.json.prev", "[")
        main.writeBytes(SecureJson.encode("{"))
        val disk = listOf(main, previous).associateWith { it.readBytes() }
        val remote = slots.mapValues { it.value.clone() }
        for (time in 3L..4L) assertFalse(backup(time) { error("unhealthy source must not touch provider") })
        assertEquals(remote.keys, slots.keys)
        remote.forEach { (slot, bytes) -> assertArrayEquals(bytes, slots[slot]) }
        disk.forEach { (file, bytes) -> assertArrayEquals(bytes, file.readBytes()) }
    }

    @Test fun quarantineOfOnlyThePredecessorAndLaterFreshPrimaryStillSuppressesExport() = runBlocking {
        val historical = source("deepmemory/summaries.json.prev.damaged-2", "corrupt")
        assertFalse(backup(3) { error("quarantined data is not empty") })
        source("deepmemory/summaries.json", "{}")
        assertFalse(backup(4) { error("fresh file is not an acknowledged recovery") })
        assertEquals("corrupt", historical.readText())
    }

    @Test fun backupRefusesBothValidOlderPredecessorAndUnfinishedHistoryWrite() = runBlocking {
        val main = source("projects.json", "not valid")
        val predecessor = source("projects.json.prev", "[]")
        assertFalse(backup(1) { error("an older generation cannot become current") })
        main.delete()
        predecessor.delete()
        val history = source("chat_sessions.json", "[]")
        val interim = source("chat_sessions.json.bak", "[]")
        assertFalse(backup(2) { error("history still has unfinished recovery") })
        assertEquals("[]", history.readText())
        assertEquals("[]", interim.readText())
    }

    @Test fun invalidRowsAndLegacyUnmigratedHistoryAreNotSilentlyOmitted() = runBlocking {
        val malformed = source("deepmemory/facts.json", """[{"id":"one","text":"valid"},{}]""")
        assertFalse(backup(1) { error("cannot omit one malformed row") })
        assertTrue(malformed.delete())
        assertFalse(backup(2, legacy = true) { error("cannot omit unmigrated history") })
    }

    @Test fun neverCreatedStoreIsHealthyAndLegacyFactRetainsItsLocalStatus() = runBlocking {
        assertTrue(backup(1) { body -> assertTrue(MemoryRestoreInput.parse(body).empty); true })
        source("deepmemory/facts.json", """[{"id":"old","text":"legacy fact"},{"id":"unknown","text":"unknown","status":"other"}]""")
        assertTrue(backup(2) { body ->
            val facts = JSONObject(body).getJSONArray("facts")
            assertEquals("CONFIRMED", facts.getJSONObject(0).getString("status"))
            assertEquals("PROVISIONAL", facts.getJSONObject(1).getString("status"))
            true
        })
    }

    @Test fun unavailableAppDirectoryCannotBeExportedAsAnEmptyProfile() = runBlocking {
        assertFalse(MemoryBackup.publishLocalSnapshot(File(temporary.root, "missing-profile"),
            explicit = { error("cannot inspect notes when app directory is missing") }) {
            error("cannot reach backup provider")
        })
    }

    @Test fun healthyPrimariesAndExplicitNotesAreExportedTogetherWithoutTaskData() = runBlocking {
        DeviceKey.override = { key }
        source("deepmemory/facts.json", """{"version":2,"facts":[{"id":"fact","text":"current"}]}""")
        source("deepmemory/summaries.json", """{"conversation":{"covered":2,"text":"summary"}}""")
        source("chat_sessions.json", """[{"id":"conversation","title":"fixture","messages":[{"role":"user","content":"question"}]}]""")
        source("projects.json", """[{"id":"project","name":"fixture project"}]""")
        source("background_tasks.json", "task payload must not be exported")
        val note = SovereignMemory.Entry("old-note", "topic", "synthetic note", 1)
        val notes = SovereignMemory.Snapshot(listOf(note), emptyList())
        assertTrue(MemoryBackup.publishLocalSnapshot(temporary.root, explicit = { notes }) { body ->
            val snapshot = MemoryRestoreInput.parse(body)
            assertEquals(1, snapshot.facts.length())
            assertEquals("summary", snapshot.summaries.getJSONObject("conversation").getString("text"))
            assertEquals("question", snapshot.sessions.single().messages.single().content)
            assertEquals("project", snapshot.projects.getJSONObject(0).getString("id"))
            assertEquals(note, snapshot.explicit?.active?.single())
            assertFalse(body.contains("task payload"))
            true
        })
    }
}
