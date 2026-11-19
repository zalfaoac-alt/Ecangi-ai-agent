package org.ecangi.agent.iaaa

import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.io.File

class SovereignMemoryTest {

    private lateinit var tempFile: File
    private lateinit var store: MemoryStore
    private lateinit var memory: SovereignMemory

    @Before
    fun setup() {
        tempFile = File.createTempFile("memory_test", ".json")
        tempFile.delete()
        store = MemoryStore(tempFile)
        memory = SovereignMemory(store, maxEntries = 5)
    }

    @After
    fun teardown() {
        tempFile.delete()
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
    fun maxEntriesEvictsOldest() = runBlocking {
        for (i in 1..7) memory.remember("k$i", "v$i")
        assertEquals(5, memory.count())
        assertTrue(memory.recall("k1").isEmpty())
        assertEquals(1, memory.recall("k7").size)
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
}
