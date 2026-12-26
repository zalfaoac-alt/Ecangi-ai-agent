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
