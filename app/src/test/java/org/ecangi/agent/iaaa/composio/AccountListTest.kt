package org.ecangi.agent.iaaa.composio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AccountListTest {
    private val direct = DirectGmailAccount.PREFIX + "abc"
    private val rules = mapOf("ca_1" to AccountRules.Rule("slack", "a"), "ca_2" to AccountRules.Rule("notion", "b"),
        direct to AccountRules.Rule("gmail", "me"))
    private fun row(id: String, state: String) = ComposioAccounts.Row(id, "slack", "label", state)

    @Test fun `the state comes from the provider and an absent account is gone`() {
        val list = AccountList.entries(rules, listOf(row("ca_1", "expired"), row("ca_3", "connected"))).associateBy {
            it.id }
        assertTrue(list.getValue("ca_1").ended)
        assertEquals(AccountList.GONE, list.getValue("ca_2").state)
        assertEquals("linked but never used yet", "connected", list.getValue("ca_3").state)
        assertNull("his direct mailbox is not the provider's to judge", list.getValue(direct).state)
        assertTrue(list.getValue(direct).direct)
    }

    @Test fun `an unread list says nothing about any account`() {
        val list = AccountList.entries(rules, null)
        assertEquals(3, list.size)
        assertTrue(list.all { it.state == null && !it.ended })
        assertFalse(list.any { it.state == AccountList.GONE })
    }

    @Test fun `forgetting one account leaves the limits of the others`() {
        AccountRules.use(object : AccountRules.Persistence {
            var text: String? = null
            override fun read() = text
            override fun write(text: String) { this.text = text }
        })
        AccountRules.visible("slack", listOf(ComposioClient.Account("ca_1", "a"), ComposioClient.Account("ca_2", "b")))
        AccountRules.update("ca_2") { it.copy(excluded = true) }
        AccountRules.forget("ca_1")
        assertEquals(setOf("ca_2"), AccountRules.all().keys)
        assertTrue(AccountRules.excluded("ca_2"))
    }
}
