package org.ecangi.agent.iaaa.promises

import org.ecangi.agent.R
import org.ecangi.agent.iaaa.promises.CommitmentFixtures.NOW
import org.junit.Assert.assertEquals
import org.junit.Test

class CommitmentHealthWordingTest {
    private val wording = CommitmentWording { "$it" }

    @Test fun everyProblemHasItsOwnWords() {
        val said = CommitmentHealth.Problem.entries.map(wording::problem)
        assertEquals(said.size, said.toSet().size)
    }

    @Test fun theReportSaysWhatWasRepairedAndWhatIsLeft() {
        assertEquals(listOf("${R.string.commit_health_never}"), wording.health(CommitmentHealth()))
        assertEquals(listOf("${R.string.commit_health_good}", "${R.string.commit_health_repaired}"),
            wording.health(CommitmentHealth(NOW, repaired = 2)))
        assertEquals(listOf("${R.string.commit_health_found}", "⚠ ${R.string.commit_health_skipped}"),
            wording.health(CommitmentHealth(NOW, setOf(CommitmentHealth.Problem.TEXT_SKIPPED))))
    }
}
