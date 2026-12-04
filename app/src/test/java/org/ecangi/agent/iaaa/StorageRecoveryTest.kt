package org.ecangi.agent.iaaa

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class StorageRecoveryTest {
    @Test fun damagedFileIsKeptUnderANewNameAndReportedOnce() {
        val dir = Files.createTempDirectory("recovery").toFile()
        val file = java.io.File(dir, "chat_sessions.json").apply { writeText("{broken") }
        StorageRecovery.takeNotes()
        val kept = StorageRecovery.moveAside(file, "The chat history file", now = 42L)!!
        assertFalse(file.exists())
        assertEquals("chat_sessions.json.damaged-42", kept.name)
        assertEquals("{broken", kept.readText())
        assertTrue(StorageRecovery.takeNotes().single().contains("chat_sessions.json.damaged-42"))
        assertTrue(StorageRecovery.takeNotes().isEmpty())
        assertNull(StorageRecovery.moveAside(file, "Missing"))
        dir.deleteRecursively()
    }

    @Test fun aQuarantineNeverOverwritesAnEarlierOneWithTheSameTimestamp() {
        val dir = Files.createTempDirectory("recovery-collision").toFile()
        try {
            val file = java.io.File(dir, "store.json").apply { writeText("first") }
            val first = StorageRecovery.moveAside(file, "Fixture", now = 42L)!!
            file.writeText("second")
            val second = StorageRecovery.moveAside(file, "Fixture", now = 42L)!!
            assertEquals("first", first.readText())
            assertEquals("second", second.readText())
            assertFalse(first == second)
        } finally { StorageRecovery.takeNotes(); dir.deleteRecursively() }
    }

    @Test fun atomicWriteReplacesWholeContentAndLeavesNoTemporaryFiles() {
        val dir = Files.createTempDirectory("atomic").toFile()
        val file = java.io.File(dir, "memory.json")
        StorageRecovery.writeAtomically(file, "[1]")
        StorageRecovery.writeAtomically(file, "[1,2]")
        assertEquals("[1,2]", file.readText())
        assertEquals(listOf("memory.json"), dir.list()!!.toList())
        dir.deleteRecursively()
    }
}
