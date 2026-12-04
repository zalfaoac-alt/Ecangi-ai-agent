package org.ecangi.agent.iaaa

import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.io.File

class SovereignMemoryTest {
    private val CUT = """[{"id":"1","key":"k","value":"""

    private lateinit var tempFile: File
    private lateinit var store: MemoryStore
    private lateinit var memory: SovereignMemory
    private lateinit var trashFile: File

    @Before
    fun setup() {
        tempFile = File.createTempFile("memory_test", ".json")
        tempFile.delete()
        store = MemoryStore(tempFile)
        trashFile = File.createTempFile("memory_trash", ".json").also { it.delete() }
        memory = SovereignMemory(store, MemoryStore(trashFile))
    }

    @After
    fun teardown() {
        tempFile.delete()
        trashFile.delete()
        File(tempFile.path + ".prev").deleteRecursively()
        File(trashFile.path + ".prev").deleteRecursively()
        tempFile.parentFile.listFiles()?.filter { it.name.startsWith(tempFile.name + ".damaged-") }?.forEach { it.delete() }
    }

    @Test
    fun rememberStoresEntry() = runBlocking {
        val entry = memory.remember("name", "إينياس")
        assertEquals("name", entry.key)
        assertEquals("إينياس", entry.value)
    }

    @Test
    fun recallReturnsMatchingEntries() = runBlocking {
        memory.remember("color", "blue")
        memory.remember("color", "red")
        assertEquals(2, memory.recall("color").size)
    }

    @Test
    fun recallEmptyReturnsEmptyList() = runBlocking {
        assertTrue(memory.recall("nothing").isEmpty())
    }

    @Test
    fun forgetByIdRemovesEntry() = runBlocking {
        val entry = memory.remember("temp", "value")
        assertTrue(memory.forget(entry.id))
        assertTrue(memory.recall("temp").isEmpty())
    }

    @Test
    fun forgetKeyRemovesAllMatching() = runBlocking {
        memory.remember("key", "v1")
        memory.remember("key", "v2")
        assertEquals(2, memory.forgetKey("key"))
    }

    @Test
    fun clearRemovesAll() = runBlocking {
        memory.remember("a", "1")
        memory.remember("b", "2")
        assertEquals(2, memory.clear())
        assertEquals(0, memory.count())
    }

    @Test
    fun nothingIsEvictedSilently() = runBlocking {
        for (i in 1..1_200) memory.remember("k$i", "v$i")
        assertEquals(1_200, memory.count())
        assertEquals(1, memory.recall("k1").size)
    }

    @Test
    fun forgetMovesToTrashAndRestoreBringsItBack() = runBlocking {
        val entry = memory.remember("family", "Sara")
        assertTrue(memory.forget(entry.id))
        assertEquals(listOf(entry), memory.trashed())
        val reloaded = SovereignMemory(MemoryStore(tempFile), MemoryStore(trashFile))
        assertEquals(listOf(entry), reloaded.trashed())
        assertTrue(reloaded.restore(entry.id))
        assertEquals(listOf(entry), reloaded.recall("family"))
        assertTrue(reloaded.trashed().isEmpty())
    }

    @Test
    fun onlyEmptyTrashDeletesForGood() = runBlocking {
        memory.remember("a", "1"); memory.remember("b", "2")
        assertEquals(2, memory.clear())
        assertEquals(2, memory.trashed().size)
        assertEquals(2, memory.emptyTrash())
        assertTrue(SovereignMemory(MemoryStore(tempFile), MemoryStore(trashFile)).trashed().isEmpty())
    }

    @Test fun emptyingTrashCannotResurrectItsEntriesFromTheAutomaticPredecessor() = runBlocking {
        val item = memory.remember("test", "inert")
        assertTrue(memory.forget(item.id))
        assertEquals(1, memory.emptyTrash())
        trashFile.writeText("{damaged after clear")
        val restarted = SovereignMemory(MemoryStore(tempFile), MemoryStore(trashFile))
        assertTrue(restarted.trashed().isEmpty())
        assertTrue(restarted.recallAll().isEmpty())
    }

    @Test fun trailingDamageUsesPredecessorAndReportsDegradedRecovery() = runBlocking {
        val old = memory.remember("old", "safe")
        memory.remember("new", "will be missing")
        tempFile.appendText("unexpected")
        StorageRecovery.takeNotes()
        assertEquals(listOf(old), MemoryStore(tempFile).load())
        assertTrue(StorageRecovery.takeNotes().single().contains("earlier verified copy"))
    }

    @Test
    fun damagedFileIsNotOverwrittenOrTreatedAsEmpty() = runBlocking {
        tempFile.writeText(CUT)
        val restarted = SovereignMemory(MemoryStore(tempFile), MemoryStore(trashFile))
        assertTrue(runCatching { restarted.count() }.exceptionOrNull() is org.ecangi.agent.iaaa.deepmemory.SecureJson.Damaged)
        assertTrue(runCatching { restarted.remember("new", "entry") }.isFailure)
        assertEquals(CUT, tempFile.readText())
        assertFalse(File(tempFile.path + ".prev").exists())
    }

    @Test fun schemaDamageRecoversValidatedPredecessorWithoutReplacingItWithDamage() = runBlocking {
        val original = memory.remember("old", "safe")
        memory.remember("later", "primary")
        val predecessor = File(tempFile.path + ".prev")
        val before = predecessor.readBytes()
        tempFile.writeText("[{}]")
        val restarted = SovereignMemory(MemoryStore(tempFile), MemoryStore(trashFile))
        assertEquals(listOf(original), restarted.recallAll())
        restarted.remember("new", "durable")
        assertArrayEquals(before, predecessor.readBytes())
        val kept = tempFile.parentFile.listFiles()!!.single { it.name.startsWith(tempFile.name + ".damaged-") }
        assertEquals("[{}]", kept.readText())
        assertEquals(setOf("old", "new"), MemoryStore(tempFile).load().map { it.key }.toSet())
    }

    @Test fun failedPredecessorWriteDoesNotPublishTheNewEntryInMemoryOrOnDisk() = runBlocking {
        val original = memory.remember("old", "safe")
        val primary = tempFile.readBytes()
        val predecessor = File(tempFile.path + ".prev")
        assertTrue(predecessor.mkdir())
        assertTrue(runCatching { memory.remember("new", "never committed") }.isFailure)
        assertEquals(listOf(original), memory.recallAll())
        assertArrayEquals(primary, tempFile.readBytes())
    }

    @Test fun aMissingPrimaryCanStillRecoverItsPreviousVersion() = runBlocking {
        val original = memory.remember("old", "safe")
        memory.remember("new", "later")
        assertTrue(tempFile.delete())
        assertEquals(listOf(original), MemoryStore(tempFile).load())
    }

    @Test
    fun persistenceSurvivesReload() = runBlocking {
        memory.remember("persist", "yes")
        val newStore = MemoryStore(tempFile)
        val newMemory = SovereignMemory(newStore)
        val results = newMemory.recall("persist")
        assertEquals(1, results.size)
        assertEquals("yes", results[0].value)
    }

    @Test fun aKeyProblemAtLoadIsNeverTreatedAsNoMemories() = kotlinx.coroutines.runBlocking {
        val dir = java.nio.file.Files.createTempDirectory("sm").toFile()
        val k = javax.crypto.KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val f = java.io.File(dir, "m.json")
        try {
            org.ecangi.agent.iaaa.deepmemory.DeviceKey.override = { k }
            MemoryStore(f).save(listOf(SovereignMemory.Entry("1", "name", "Rita")))
            org.ecangi.agent.iaaa.deepmemory.DeviceKey.override = { null }                // Keystore busy
            assertTrue(runCatching { MemoryStore(f).load() }.exceptionOrNull() is org.ecangi.agent.iaaa.deepmemory.SecureJson.Damaged)
            org.ecangi.agent.iaaa.deepmemory.DeviceKey.override = { k }
            assertEquals("Rita", MemoryStore(f).load().single().value)                     // still there
        } finally { org.ecangi.agent.iaaa.deepmemory.DeviceKey.override = null; dir.deleteRecursively() }
    }
}
