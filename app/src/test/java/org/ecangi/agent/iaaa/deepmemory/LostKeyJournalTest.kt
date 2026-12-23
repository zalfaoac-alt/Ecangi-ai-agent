package org.ecangi.agent.iaaa.deepmemory

import org.ecangi.agent.iaaa.deepmemory.LostKeyJournal.Phase
import org.ecangi.agent.iaaa.deepmemory.LostKeyJournal.Step
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class LostKeyJournalTest {
    @get:Rule val tmp = TemporaryFolder()
    private val journal by lazy { LostKeyJournal(tmp.root) }
    private fun file() = tmp.root.listFiles().orEmpty().single()

    @Test fun everyStepIsReadBackAsWrittenAndAloneInItsFile() {
        assertNull(journal.read())
        for (phase in Phase.entries) for (nothing in listOf(false, true)) {
            val step = Step(phase, 1_797_984_111_000, nothing)
            journal.write(step)
            assertEquals(step, LostKeyJournal(tmp.root).read())
            file()
        }
        repeat(2) { journal.clear() }
        assertNull(journal.read())
    }

    @Test fun aDamagedFileNeverSaysThatNothingIsUnderWay() {
        journal.write(Step(Phase.MOVING, 12))
        for (bad in listOf("", "MOVING", "MOVING x", "OTHER 12", "\u0000\u0001")) {
            file().writeText(bad)
            assertEquals(bad, Step(Phase.AWAITING_RESTORE, 0), journal.read())
        }
    }

    @Test fun aWriteThatCannotFinishLeavesTheStepBefore() {
        val before = Step(Phase.MOVING, 12, nothingToRestore = true)
        journal.write(before)
        val blocked = File(file().path + ".part")
        assertTrue(blocked.mkdirs())
        assertFalse(runCatching { journal.write(Step(Phase.NEW_KEY, 12)) }.isSuccess)
        assertEquals(before, journal.read())
    }
}
