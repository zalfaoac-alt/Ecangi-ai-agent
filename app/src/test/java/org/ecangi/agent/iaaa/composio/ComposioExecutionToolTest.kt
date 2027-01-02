package org.ecangi.agent.iaaa.composio

import kotlinx.coroutines.async
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.ecangi.agent.cleanv2.SessionToolApproval
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ComposioExecutionToolTest {
    @Test fun strictApprovalRequiresOneOfTheAccountsShownAndIsNeverRemembered() = runBlocking {
        val approvals = SessionToolApproval()
        val answer = async {
            approvals.confirmConnector("Example", "May incur a charge.", listOf("coup_a" to "A", "coup_b" to "B"),
                strict = true, allowRemember = true)
        }
        val pending = approvals.pending.filterNotNull().first()
        val card = checkNotNull(pending.connector)
        assertFalse(card.allowRemember)
        approvals.decide(pending.id, true)
        card.submit("coup_b", true)
        card.submit("coup_x", false)
        kotlinx.coroutines.yield()
        assertFalse(answer.isCompleted)
        card.submit("coup_b", false)
        assertEquals("coup_b", answer.await()?.account)
        assertNull(approvals.pending.value)
    }

    @Test fun denialCancelsAndOldSelectionCannotAuthorizeNextCard() = runBlocking {
        val approvals = SessionToolApproval()
        fun ask() = async {
            approvals.confirmConnector("Example", "Write", listOf("coup_a" to "A"), strict = false,
                allowRemember = true)
        }
        val first = ask()
        val oldCard = approvals.pending.filterNotNull().first()
        approvals.decide(oldCard.id, false)
        assertNull(first.await())
        val second = ask()
        val card = approvals.pending.filterNotNull().first()
        oldCard.connector?.submit("coup_a", true)
        kotlinx.coroutines.yield()
        assertFalse(second.isCompleted)
        card.connector?.submit("coup_a", true)
        assertTrue(second.await()?.remember == true)
    }
}
