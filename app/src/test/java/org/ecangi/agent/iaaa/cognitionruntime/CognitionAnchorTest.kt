package org.ecangi.agent.iaaa.cognitionruntime

import org.ecangi.agent.iaaa.deepmemory.CommitGate
import org.ecangi.agent.iaaa.improve.*
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files

class CognitionAnchorTest {
    @Test fun exactAnchorIsReopenedAndCorruptionDoesNotResetHistory() {
        val dir = Files.createTempDirectory("cognition-anchor").toFile()
        val journal = requireNotNull(openCognitionJournal(dir, CommitGate.ALWAYS))
        val original = requireNotNull(journal.read())
        val file = File(dir, "anchor.sealed")
        val bytes = file.readBytes()
        assertEquals(original, openCognitionJournal(dir, CommitGate.ALWAYS)?.read())
        file.writeText("invalid")
        assertNull(openCognitionJournal(dir, CommitGate.ALWAYS))
        assertEquals("invalid", file.readText())
        file.writeBytes(bytes)
        assertEquals(original, openCognitionJournal(dir, CommitGate.ALWAYS)?.read())
    }

    @Test fun refusedInitialAnchorCannotBeSilentlyReinitialized() {
        val dir = Files.createTempDirectory("cognition-no-anchor").toFile()
        assertNull(openCognitionJournal(dir, CommitGate { false }))
        assertNull(openCognitionJournal(dir, CommitGate.ALWAYS))
        assertTrue(File(dir, "snapshots").listFiles()!!.isNotEmpty())
    }
}
