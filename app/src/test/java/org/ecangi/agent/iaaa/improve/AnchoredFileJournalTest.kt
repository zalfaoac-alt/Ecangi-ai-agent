package org.ecangi.agent.iaaa.improve

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AnchoredFileJournalTest {
    @get:Rule val temporary = TemporaryFolder()
    private val initial = ImprovementHistory.initialize(StrategySettings(1, 1, 90))

    private class Anchor : HistoryAnchorAuthority {
        var current: ImprovementHistory.Anchor? = null
        var refuse = false
        override fun read() = current
        override fun seal(expected: ImprovementHistory.Anchor?, next: ImprovementHistory.Anchor): Boolean {
            if (refuse || expected != current) return false
            current = next
            return true
        }
    }

    @Test fun restartReadsExactAnchoredSnapshotAndNeverSilentlyInitializes() {
        val directory = temporary.newFolder()
        val anchor = Anchor()
        val journal = AnchoredFileJournal(directory, anchor)
        assertNull(journal.read())
        assertTrue(journal.initialize(initial))
        assertFalse(journal.initialize(initial))
        val next = initial.reserve("a".repeat(64), 1)!!
        assertTrue(journal.append(initial.anchor, next))
        val reopened = AnchoredFileJournal(directory, anchor)
        assertEquals(next.records, reopened.read()!!.records)
        assertNull(ImprovementHistory.restore(reopened.read()!!.records.dropLast(1), next.anchor))
    }

    @Test fun failedAnchorSealKeepsPreviousHistoryAndStaleWriterCannotReplace() {
        val directory = temporary.newFolder()
        val anchor = Anchor()
        val journal = AnchoredFileJournal(directory, anchor)
        assertTrue(journal.initialize(initial))
        val a = initial.reserve("a".repeat(64), 1)!!
        val b = initial.reserve("b".repeat(64), 2)!!
        anchor.refuse = true
        assertFalse(journal.append(initial.anchor, a))
        assertEquals(initial.anchor, journal.read()!!.anchor)
        anchor.refuse = false
        assertTrue(journal.append(initial.anchor, b))
        assertFalse(journal.append(initial.anchor, a))
        assertEquals(b.records, journal.read()!!.records)
    }

    @Test fun collisionAtCommitNeverReplacesTheExistingSnapshot() {
        val directory = temporary.newFolder()
        val anchor = Anchor().apply { current = initial.anchor }
        val journal = AnchoredFileJournal(directory, anchor)
        val target = File(directory, "${initial.anchor.head}.json")
        assertFalse(journal.materializeSealedInitial(initial) { publish ->
            target.writeText("synthetic collision")
            publish()
            true
        })
        assertEquals("synthetic collision", target.readText())
        assertEquals(initial.anchor, anchor.read())
        assertNull(journal.read())
    }

    @Test fun lockedPublicationRefusesAndCanResumeTheSealedGenesis() {
        val directory = temporary.newFolder()
        val anchor = Anchor().apply { current = initial.anchor }
        val journal = AnchoredFileJournal(directory, anchor)
        val lock = File(directory, ".publish.lock").toPath()
        java.nio.channels.FileChannel.open(lock, java.nio.file.StandardOpenOption.CREATE,
            java.nio.file.StandardOpenOption.WRITE).use { channel ->
            channel.lock().use {
                assertFalse(journal.materializeSealedInitial(initial) { publish -> publish(); true })
                assertNull(journal.read())
            }
        }
        assertTrue(journal.materializeSealedInitial(initial) { publish -> publish(); true })
        assertEquals(initial.anchor, journal.read()?.anchor)
    }

    @Test fun corruptedOrMissingReferencedSnapshotFailsClosed() {
        val directory = temporary.newFolder()
        val anchor = Anchor()
        val journal = AnchoredFileJournal(directory, anchor)
        assertTrue(journal.initialize(initial))
        val snapshot = File(directory, "${initial.anchor.head}.json")
        snapshot.writeText("damaged")
        assertNull(journal.read())
        assertFalse(journal.initialize(initial))
        assertFalse(journal.append(initial.anchor, initial.reserve("a".repeat(64), 1)!!))
    }
}
