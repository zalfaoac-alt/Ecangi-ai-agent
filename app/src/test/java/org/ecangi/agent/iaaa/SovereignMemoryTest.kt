package org.ecangi.agent.iaaa

import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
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
        tempFile.parentFile.listFiles()?.filter { it.name.startsWith(tempFile.name + ".damaged-") }?.forEach {
            it.delete() }
    }

    @Test
    fun rememberStoresEntry() = runBlocking {
        val entry = memory.remember("name", "إينياس")
        assertEquals("name", entry.key)
        assertEquals("إينياس", entry.value)
    }

    // P5 (owner, Dec 10 2026): a new value for the same key replaces the old one, which stays restorable in the trash.
    @Test
    fun aNewValueForTheSameKeyReplacesTheOldOneWhichGoesToTheTrash() = runBlocking {
        memory.remember("color", "blue")
        memory.remember("color", "red")
        assertEquals(listOf("red"), memory.recall("color").map { it.value })
        assertEquals(listOf("blue"), memory.trashed().map { it.value })
        memory.remember("car", "Kia")
        assertEquals(listOf("red"), memory.recall("color").map { it.value })   // other keys untouched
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
        // P5: the second value already replaced the first (moved to the trash), so one active entry is forgotten.
        assertEquals(1, memory.forgetKey("key"))
        assertEquals(2, memory.trashed().size)
        assertTrue(memory.recall("key").isEmpty())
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

    @Test
    fun damagedFileIsSetAsideNotOverwritten() = runBlocking {
        tempFile.writeText(CUT) // cut off mid-write
        StorageRecovery.takeNotes()
        val fresh = SovereignMemory(MemoryStore(tempFile), MemoryStore(trashFile))
        assertEquals(0, fresh.count())
        fresh.remember("new", "entry")
        val kept = tempFile.parentFile.listFiles()!!.single { it.name.startsWith(tempFile.name + ".damaged-") }
        assertEquals(CUT, kept.readText())
        assertTrue(StorageRecovery.takeNotes().single().contains("memory file"))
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

    @Test fun failedRememberIsNotReadOrPersistedOnTheNextWrite() = runBlocking {
        val key = javax.crypto.KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val device = org.ecangi.agent.iaaa.deepmemory.DeviceKey
        try {
            device.override = { key }
            val before = memory.remember("baseline", "fixture")
            val bytes = tempFile.readBytes()
            device.override = { null }
            assertTrue(runCatching { memory.remember("failed", "unsaved fixture") }.isFailure)
            assertArrayEquals(bytes, tempFile.readBytes())
            assertEquals(listOf(before), memory.recallAll())
            device.override = { key }
            val after = memory.remember("later", "persisted fixture")
            assertEquals(listOf(before, after), SovereignMemory(store, MemoryStore(trashFile)).recallAll())
        } finally {
            device.override = null
        }
    }

    @Test fun aKeyProblemAtLoadIsNeverTreatedAsNoMemories() = kotlinx.coroutines.runBlocking {
        val dir = java.nio.file.Files.createTempDirectory("sm").toFile()
        val k = javax.crypto.KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val f = java.io.File(dir, "m.json")
        try {
            org.ecangi.agent.iaaa.deepmemory.DeviceKey.override = { k }
            MemoryStore(f).save(listOf(SovereignMemory.Entry("1", "name", "Rita")))
            org.ecangi.agent.iaaa.deepmemory.DeviceKey.override = { null }                // Keystore busy
            assertTrue(runCatching { MemoryStore(
                f).load() }.exceptionOrNull() is org.ecangi.agent.iaaa.deepmemory.SecureJson.Damaged)
            org.ecangi.agent.iaaa.deepmemory.DeviceKey.override = { k }
            assertEquals("Rita", MemoryStore(f).load().single().value)                     // still there
        } finally { org.ecangi.agent.iaaa.deepmemory.DeviceKey.override = null; dir.deleteRecursively() }
    }
    @Test fun failedTrashWriteDoesNotChangeWhatTheCurrentSessionRecalls() = runBlocking {
        val entry = memory.remember("test", "fixture")
        val blocked = File(trashFile.path + ".tmp").apply { mkdir() }
        try {
            assertTrue(runCatching { memory.forget(entry.id) }.isFailure)
            assertEquals(listOf(entry), memory.recallAll())
            assertTrue(memory.trashed().isEmpty())
        } finally { blocked.delete() }
    }

    @Test fun aWrittenTrashDecisionHidesAnOldActiveCopyEvenAfterRestart() = runBlocking {
        val entry = memory.remember("test", "fixture")
        val blocked = File(tempFile.path + ".tmp").apply { mkdir() }
        try {
            assertTrue(runCatching { memory.forget(entry.id) }.isFailure)
            assertTrue(memory.recallAll().isEmpty())
            val reopened = SovereignMemory(store, MemoryStore(trashFile))
            assertTrue(reopened.recallAll().isEmpty())
            assertEquals(listOf(entry), reopened.trashed())
            assertTrue(runCatching { reopened.emptyTrash() }.isFailure)
            assertEquals(listOf(entry), reopened.trashed())
        } finally { blocked.delete() }
        val retried = SovereignMemory(store, MemoryStore(trashFile))
        assertEquals(1, retried.emptyTrash())
        assertTrue(SovereignMemory(store, MemoryStore(trashFile)).recallAll().isEmpty())
    }

    @Test fun restoringARecordCannotExposeItWhileTrashRemovalFails() = runBlocking {
        val entry = memory.remember("test", "fixture")
        assertTrue(memory.forget(entry.id))
        val blocked = File(trashFile.path + ".tmp").apply { mkdir() }
        try {
            assertTrue(runCatching { memory.restore(entry.id) }.isFailure)
            assertTrue(memory.recallAll().isEmpty())
            val reopened = SovereignMemory(store, MemoryStore(trashFile))
            assertTrue(reopened.recallAll().isEmpty())
            assertEquals(listOf(entry), reopened.trashed())
        } finally { blocked.delete() }
        val retried = SovereignMemory(store, MemoryStore(trashFile))
        assertTrue(retried.restore(entry.id))
        assertEquals(listOf(entry), retried.recallAll())
    }
    @Test fun unreadableTrashCannotRevealAnInterruptedActiveCopy() = runBlocking {
        val entry = memory.remember("test", "fixture")
        val blocked = File(tempFile.path + ".tmp").apply { mkdir() }
        try {
            assertTrue(runCatching { memory.forget(entry.id) }.isFailure)
        } finally { blocked.delete() }
        val activeBytes = tempFile.readBytes()
        val broken = "not a trash record".toByteArray()
        trashFile.writeBytes(broken)
        val reopened = SovereignMemory(store, MemoryStore(trashFile))
        assertTrue(runCatching { reopened.recallAll() }
            .exceptionOrNull() is org.ecangi.agent.iaaa.deepmemory.SecureJson.Damaged)
        assertArrayEquals(broken, trashFile.readBytes())
        assertArrayEquals(activeBytes, tempFile.readBytes())
    }
}
