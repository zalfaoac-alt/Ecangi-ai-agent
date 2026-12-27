package org.ecangi.agent.cleanv2.components

import org.ecangi.agent.iaaa.composio.AccountList
import org.ecangi.agent.iaaa.composio.ComposioAccounts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class AccountLinkTest {
    @Test fun `a working or unknown link needs no words and every other state has its own`() {
        assertNull(AccountLinkWords.state("connected"))
        assertNull(AccountLinkWords.state("unknown"))
        assertNull(AccountLinkWords.state(null))
        val states = listOf("expired", "revoked", "pending", "not_connected",
            AccountList.GONE).map(AccountLinkWords::state)
        states.forEach(::assertNotNull)
        assertEquals(5, states.toSet().size)
    }

    @Test fun `each ending of a link is said differently`() {
        assertEquals(4, ComposioAccounts.End.entries.map { AccountLinkWords.ended(false, it) }.toSet().size)
        val direct = AccountLinkWords.ended(true, ComposioAccounts.End.GONE_APP_NOT_CONFIRMED)
        assertEquals("the app password stays valid at Google", true, direct.contains("Google"))
    }
}
