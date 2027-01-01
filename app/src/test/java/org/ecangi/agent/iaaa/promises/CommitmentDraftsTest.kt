package org.ecangi.agent.iaaa.promises

import org.ecangi.agent.iaaa.promises.CommitmentFixtures.NOW
import org.ecangi.agent.iaaa.promises.CommitmentFixtures.TODAY
import org.ecangi.agent.iaaa.promises.CommitmentFixtures.row
import org.ecangi.agent.iaaa.promises.CommitmentFixtures.with
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CommitmentDraftsTest {
    private val late = row("a1", PromiseKind.OWED_TO_OWNER, TODAY.minusDays(1))

    @Test fun onlyLateThingsOwedToHimGetADraftOnce() {
        val rows = listOf(late, row("b2", due = TODAY.minusDays(1)), row("c3", PromiseKind.OWED_TO_OWNER, TODAY),
            late.copy(id = "d4").with { it.copy(draft = "Any news?") }, late.copy(id = "e5", needsReview = true))
        assertEquals(listOf("a1"), CommitmentDrafts.wanted(rows, CommitmentSettings(), NOW).map { it.id })
        assertTrue(CommitmentDrafts.wanted(rows, CommitmentSettings(drafts = false), NOW).isEmpty())
    }

    @Test fun aDraftIsShortAndHoldsNoPrivateNumberAndTheAddressIsNotSent() {
        assertEquals("Hi Dana, any news?", CommitmentDrafts.clean(" Hi Dana, any news? \n"))
        assertEquals("", CommitmentDrafts.clean("a ".repeat(400)))
        assertEquals("", CommitmentDrafts.clean("Pay to 4111 1111 1111 1111"))
        assertFalse("dana@example.test" in CommitmentDrafts.prompt(late))
    }
}
