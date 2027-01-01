package org.ecangi.agent.iaaa

import java.nio.file.Files
import java.io.File
import org.junit.Test
import org.junit.Assert.assertEquals

/** Legacy storage also preserves earlier recovery copies if a timestamp is reused. */
class AuditDotStorageRecoveryCollisionTest {
    @Test fun aSecondLossMustNotReplacePreviouslyKeptHistory() {
        val dir = Files.createTempDirectory("dot-storage-collision").toFile()
        try {
            val kept = File(dir, "chat_sessions.json.damaged-42").apply { writeText("earlier") }
            val file = File(dir, "chat_sessions.json").apply { writeText("later") }
            runCatching { StorageRecovery.moveAside(file, "synthetic", 42L) }
            assertEquals("earlier", kept.readText())
        } finally {
            dir.deleteRecursively()
            StorageRecovery.takeNotes()
        }
    }
}
