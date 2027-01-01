package org.ecangi.agent.iaaa.promises

import org.ecangi.agent.iaaa.promises.CommitmentFixtures.row
import org.ecangi.agent.iaaa.promises.CommitmentFixtures.with
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CommitmentPeopleTest {
    @Test fun oneAddressIsOnePersonAndASharedNameIsNot() {
        val rows = listOf(row("a1"),
            row("b2", PromiseKind.OWED_TO_OWNER).copy(counterpartyAddress = "Dana@Example.test"),
            row("c3").copy(counterpartyAddress = "dana@elsewhere.test"),
            row("d4").copy(status = PromiseStatus.DONE))
        val people = CommitmentPeople.all(rows)
        assertEquals(2, people.size)
        val first = people.first()
        assertEquals(1, first.owed.size)
        assertEquals(1, first.owes.size)
        assertEquals(1, first.finished)
        assertEquals(listOf("Dana <dana@elsewhere.test>"), first.maybeSame)
    }

    @Test fun aBareNameBelongsToItsOwnSource() {
        val chat = row("a1").copy(counterpartyAddress = "", sourceAccount = CommitmentChats.ACCOUNT)
        val file = chat.copy(id = "b2", sourceAccount = CommitmentFiles.ACCOUNT)
        assertNotEquals(CommitmentPeople.key(chat), CommitmentPeople.key(file))
        assertEquals("Dana", CommitmentPeople.label(chat))
    }

    @Test fun searchFindsNameOrAddressAndForgetsWhatWasNotACommitment() {
        val gone = row("b2").copy(counterpartyName = "Rami", counterpartyAddress = "rami@example.test")
            .with { it.copy(stage = CommitmentStage.DISMISSED) }
        val rows = listOf(row("a1"), gone)
        assertEquals(1, CommitmentPeople.matching(rows, " DANA ").size)
        assertEquals(1, CommitmentPeople.matching(rows, "dana@exa").size)
        assertTrue(CommitmentPeople.matching(rows, "Rami").isEmpty())
        assertTrue(CommitmentPeople.matching(rows, " ").isEmpty())
    }
}
