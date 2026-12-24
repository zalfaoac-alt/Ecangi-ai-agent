package org.ecangi.agent.iaaa.promises

import org.ecangi.agent.iaaa.promises.CommitmentFixtures.row
import org.ecangi.agent.iaaa.promises.CommitmentFixtures.with
import org.junit.Assert.assertEquals
import org.junit.Test

class CommitmentMergeTest {
    @Test fun aDecisionTakenMeanwhileIsNeverOverwritten() {
        val asked = listOf(row("a1"), row("b2"))
        val decided = asked.first().copy(status = PromiseStatus.DISMISSED)
        val after = CommitmentMerge.replace(listOf(decided, asked.last()), asked) { rows ->
            rows.map { row -> row.with { it.copy(postponed = 5) } }
        }
        assertEquals(decided, after.first())
        assertEquals(5, after.last().track?.postponed)
    }

    @Test fun anUnsafeResultIsNotKept() {
        val rows = listOf(row("a1"))
        val after = CommitmentMerge.replace(rows, rows) { asked ->
            asked.map { row -> row.with { it.copy(draft = "x".repeat(900)) } }
        }
        assertEquals(rows, after)
    }

    @Test fun theSameSentenceIsAddedOnceWhateverItsState() {
        val done = row("a1").copy(status = PromiseStatus.DONE)
        val again = row("a1").copy(id = "other_id")
        assertEquals(listOf(done, row("b2")), CommitmentMerge.add(listOf(done), listOf(again, row("b2"), row("b2"))))
    }
}
