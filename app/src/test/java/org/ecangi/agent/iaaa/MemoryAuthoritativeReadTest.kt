package org.ecangi.agent.iaaa

import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.deepmemory.SecureJson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Test

class MemoryAuthoritativeReadTest {
    private fun fixture(block: (File, File, SovereignMemory) -> Unit) {
        val root = Files.createTempDirectory("memory-read-").toFile()
        try {
            val active = File(root, "active.json")
            val trash = File(root, "trash.json")
            block(active, trash, SovereignMemory(MemoryStore(active), MemoryStore(trash)))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test fun unfinishedActiveWriteIsNotAnEmptyBackup() = fixture { active, _, memory ->
        val staged = File(active.path + ".tmp").apply { writeText("[]") }
        assertThrows(SecureJson.Damaged::class.java) { runBlocking { memory.snapshotForBackup() } }
        assertFalse(active.exists())
        assertEquals("[]", staged.readText())
    }

    @Test fun unfinishedTrashWriteDoesNotAllowAuthorityToBeDiscarded() = fixture { _, trash, memory ->
        val staged = File(trash.path + ".prev.tmp").apply { writeText("[]") }
        assertThrows(SecureJson.Damaged::class.java) { runBlocking { memory.snapshotForBackup() } }
        assertThrows(SecureJson.Damaged::class.java) { runBlocking { memory.recall("") } }
        assertFalse(trash.exists())
        assertEquals("[]", staged.readText())
    }

    @Test fun validPrefixDoesNotMakeDamagedNotesAuthoritative() = fixture { active, _, memory ->
        val body = """[{"id":"note","key":"sample","value":"content"}] trailing"""
        active.writeText(body)
        assertThrows(SecureJson.Damaged::class.java) { runBlocking { memory.snapshotForBackup() } }
        assertEquals(body, active.readText())
    }

    @Test fun committedPrimaryIsAuthoritativeIfStagingCopyAlsoExists() = fixture { active, _, memory ->
        MemoryStore(active).save(listOf(SovereignMemory.Entry("note", "sample", "content", 1)))
        val staged = File(active.path + ".tmp").apply { writeText("interrupted") }
        assertEquals("note", runBlocking { memory.snapshotForBackup() }.active.single().id)
        assertEquals("interrupted", staged.readText())
    }
}
