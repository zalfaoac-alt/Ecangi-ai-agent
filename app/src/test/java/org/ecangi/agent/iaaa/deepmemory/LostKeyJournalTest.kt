package org.ecangi.agent.iaaa.deepmemory

import org.ecangi.agent.iaaa.deepmemory.LostKeyJournal.Phase
import org.ecangi.agent.iaaa.deepmemory.LostKeyJournal.Step
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class LostKeyJournalTest {
    @get:Rule val tmp = TemporaryFolder()
    private val journal get() = LostKeyJournal(tmp.root)

    @Test fun everyStepSurvivesARestartAndNothingIsUnderWayBeforeOrAfter() {
        assertNull(journal.read())
        for (phase in Phase.entries) for (empty in listOf(true, false)) {
            val step = Step(phase, 12, empty)
            journal.write(step)
            assertEquals(step, journal.read())
        }
        journal.clear()
        journal.clear()
        assertNull(journal.read())
    }

    /** Never read as "nothing is under way": that would let an empty memory be backed up as if it were his. */
    @Test fun aJournalThatCannotBeUnderstoodStillSaysThatRecoveryIsUnfinished() {
        listOf("", "?", "MOVING", "MOVING soon", "ELSEWHERE 5").forEach {
            File(tmp.root, "eagle_lost_key_recovery").writeText(it)
            assertEquals(it, Phase.AWAITING_RESTORE, journal.read()?.phase)
        }
    }

    @Test fun aWriteThatWasCutShortLeavesTheStepBeforeIt() {
        val step = Step(Phase.MOVING, 7)
        journal.write(step)
        File(tmp.root, "eagle_lost_key_recovery.part").writeText("NEW_K")
        assertEquals(step, journal.read())
        journal.write(step.copy(phase = Phase.NEW_KEY))
        assertEquals(Phase.NEW_KEY, journal.read()?.phase)
    }
}
