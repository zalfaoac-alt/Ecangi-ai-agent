package org.ecangi.agent.iaaa.cognitionruntime

import org.ecangi.agent.iaaa.deepmemory.CommitGate
import org.ecangi.agent.iaaa.improve.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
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
        val snapshots = File(dir, "snapshots").also { assertTrue(it.mkdir()) }
        val unsealed = CognitionAnchor(File(dir, "anchor.sealed"), CommitGate { false })
        assertFalse(AnchoredFileJournal(snapshots, unsealed).initialize(
            ImprovementHistory.initialize(ControlledLab.baseline)))
        assertNull(openCognitionJournal(dir, CommitGate { false }))
        assertNull(openCognitionJournal(dir, CommitGate.ALWAYS))
        assertTrue(File(dir, "snapshots").listFiles()!!.isNotEmpty())
    }

    @Test fun interruptedFirstBootstrapCanResumeWithoutDiscardingHistory() {
        val dir = Files.createTempDirectory("cognition-first-stop").toFile()
        assertNull(openCognitionJournal(dir, CommitGate { false }))
        val restored = requireNotNull(openCognitionJournal(dir, CommitGate.ALWAYS))
        val snapshot = requireNotNull(restored.read())
        assertEquals(ImprovementHistory.initialize(ControlledLab.baseline).anchor, snapshot.anchor)
        assertEquals(1, snapshot.records.size)
        assertEquals(snapshot, openCognitionJournal(dir, CommitGate.ALWAYS)?.read())
    }

    @Test fun sealedInitialAnchorWithoutSnapshotCanRecoverExactBaseline() {
        val dir = Files.createTempDirectory("cognition-sealed-first").toFile()
        val initial = ImprovementHistory.initialize(ControlledLab.baseline)
        val authority = CognitionAnchor(File(dir, "anchor.sealed"), CommitGate.ALWAYS)
        assertTrue(authority.seal(null, initial.anchor))
        assertEquals(initial.anchor, openCognitionJournal(dir, CommitGate.ALWAYS)?.read()?.anchor)
    }

    @Test fun interruptionBetweenSealAndPublishRequiresAnotherLivePermit() {
        val dir = Files.createTempDirectory("cognition-seal-stop").toFile()
        var steps = 0
        assertNull(openCognitionJournal(dir, CommitGate { step ->
            if (++steps == 1) { step(); true } else false
        }))
        assertTrue(File(dir, "anchor.sealed").isFile)
        assertNull(openCognitionJournal(dir, CommitGate { false }))
        val snapshot = requireNotNull(openCognitionJournal(dir, CommitGate.ALWAYS)?.read())
        assertEquals(ImprovementHistory.initialize(ControlledLab.baseline).anchor, snapshot.anchor)
        assertEquals(1, snapshot.records.size)
    }
}
