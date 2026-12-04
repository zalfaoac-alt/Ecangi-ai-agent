package org.ecangi.agent.iaaa.deepmemory

import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.IOException
import java.util.UUID

class MemoryBackupGenerationTest {
    private class TestFolder : MemoryBackupGeneration.Directory {
        val data = linkedMapOf("old" to ("Eagle-memory.eagle" to byteArrayOf(9, 7)))
        var corruptStage = false
        var corruptFinal = false
        var refuseRename = false
        var reuseOld = false
        var divergeBeforeRename = false
        var renames = 0
        val writes = mutableListOf<String>()
        override fun documents() = data.map { MemoryBackupGeneration.Document(it.key, it.value.first) }
        override fun create(name: String): String {
            if (reuseOld) return "old"
            data["staged"] = name to byteArrayOf()
            return "staged"
        }
        override fun write(id: String, bytes: ByteArray) {
            writes += id
            data[id] = data.getValue(id).first to (if (corruptStage) bytes.dropLast(1).toByteArray() else bytes.copyOf())
        }
        override fun read(id: String, limit: Int): ByteArray {
            if (id == "staged" && divergeBeforeRename) data["old"] = "externally-renamed.eagle" to byteArrayOf(9, 7)
            return data.getValue(id).second.copyOf()
        }
        override fun rename(id: String, name: String): String {
            renames++
            if (refuseRename) throw IOException("rename refused")
            val prior = data.remove(id)!!.second
            data[name] = name to (if (corruptFinal) prior + byteArrayOf(3) else prior)
            return name
        }
        override fun remove(id: String) { data.remove(id) }
    }

    private val sealed = byteArrayOf(4, 1, 5)

    @Test fun successfulReadBackPublishesNewGenerationWithoutReplacingOlderBackup() {
        val f = TestFolder()
        val first = MemoryBackupGeneration.publish(f, UUID.randomUUID(), 5, sealed)
        val next = MemoryBackupGeneration.publish(f, UUID.randomUUID(), 5, sealed)
        assertNotEquals(first, next)
        assertEquals(listOf("staged", "staged"), f.writes)
        assertEquals(setOf("old", first, next), f.data.keys)
        assertArrayEquals(byteArrayOf(9, 7), f.data.getValue("old").second)
        assertArrayEquals(sealed, f.data.getValue(first).second)
        assertArrayEquals(sealed, f.data.getValue(next).second)
    }

    @Test fun corruptedStageOrFinalOrRefusedRenameLeaveLastGoodGenerationUntouched() {
        for (change in listOf<TestFolder.() -> Unit>({ corruptStage = true }, { corruptFinal = true }, { refuseRename = true })) {
            val f = TestFolder()
            val good = MemoryBackupGeneration.publish(f, UUID.randomUUID(), 5, sealed)
            f.change()
            assertTrue(runCatching { MemoryBackupGeneration.publish(f, UUID.randomUUID(), 6, sealed) }.isFailure)
            assertEquals(setOf("old", good), f.data.keys)
            assertArrayEquals(sealed, f.data.getValue(good).second)
        }
    }

    @Test fun aProviderReturningAnExistingIdCannotCauseWritingToIt() {
        val f = TestFolder().apply { reuseOld = true }
        assertTrue(runCatching { MemoryBackupGeneration.publish(f, UUID.randomUUID(), 5, sealed) }.isFailure)
        assertTrue(f.writes.isEmpty())
        assertEquals(setOf("old"), f.data.keys)
        assertArrayEquals(byteArrayOf(9, 7), f.data.getValue("old").second)
    }

    @Test fun changedDestinationListingPreventsRename() {
        val f = TestFolder().apply { divergeBeforeRename = true }
        assertTrue(runCatching { MemoryBackupGeneration.publish(f, UUID.randomUUID(), 5, sealed) }.isFailure)
        assertEquals(0, f.renames)
        assertEquals(setOf("old"), f.data.keys)
        assertArrayEquals(byteArrayOf(9, 7), f.data.getValue("old").second)
    }

    @Test fun readbackRejectsOverlongStreamInsteadOfSilentlyTruncating() {
        assertArrayEquals(sealed, MemoryBackupGeneration.readBounded(ByteArrayInputStream(sealed), 3))
        assertThrows(IllegalStateException::class.java) { MemoryBackupGeneration.readBounded(ByteArrayInputStream(sealed), 2) }
    }
}
