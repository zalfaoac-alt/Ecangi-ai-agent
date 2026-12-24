package org.ecangi.agent.iaaa.composio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class AccountRulesTest {
    private class Memory : AccountRules.Persistence {
        var text: String? = null
        override fun read() = text
        override fun write(text: String) { this.text = text }
    }

    private val memory = Memory()
    private val a = ComposioClient.Account("ca_1", "me@home.test")
    private val b = ComposioClient.Account("ca_2", "me@work.test")

    @Before fun fresh() = AccountRules.use(memory)

    @Test fun aNewAccountIsNeutralAndRemembered() {
        assertEquals(listOf(a, b), AccountRules.visible("gmail", listOf(a, b)))
        assertEquals(setOf("ca_1", "ca_2"), AccountRules.all().keys)
        assertEquals("gmail", AccountRules.all().getValue("ca_1").toolkit)
        assertFalse(AccountRules.needsApproval("ca_1"))
    }

    @Test fun anAliasReplacesTheLabelEverywhereItIsShown() {
        AccountRules.visible("gmail", listOf(a, b))
        AccountRules.update("ca_1") { it.copy(alias = "  Personal\n ") }
        assertEquals(listOf("Personal", "me@work.test"), AccountRules.visible("gmail", listOf(a, b)).map { it.label })
    }

    @Test fun anExcludedAccountIsNeverOffered() {
        AccountRules.visible("gmail", listOf(a, b))
        AccountRules.update("ca_2") { it.copy(excluded = true) }
        assertEquals(listOf("ca_1"), AccountRules.visible("gmail", listOf(a, b)).map { it.id })
        assertTrue(AccountRules.visible("gmail", listOf(b)).isEmpty())
    }

    @Test fun aWorkAccountAlwaysNeedsApprovalAndAnUnknownOneDoesNot() {
        AccountRules.visible("outlook", listOf(b))
        AccountRules.update("ca_2") { it.copy(kind = AccountRules.Kind.WORK) }
        assertTrue(AccountRules.needsApproval("ca_2"))
        assertFalse(AccountRules.needsApproval("ca_9"))
        assertFalse(AccountRules.needsApproval(null))
    }

    @Test fun rulesSurviveARestartAndOnlyKnownAccountsCanBeChanged() {
        AccountRules.visible("gmail", listOf(a))
        AccountRules.update("ca_1") { it.copy(alias = "x".repeat(AccountRules.MAX_ALIAS + 10), excluded = true) }
        AccountRules.update("ca_404") { it.copy(excluded = true) }
        AccountRules.use(memory)
        val rule = AccountRules.all().getValue("ca_1")
        assertEquals(AccountRules.MAX_ALIAS, rule.alias.length)
        assertTrue(rule.excluded)
        assertFalse("ca_404" in AccountRules.all())
    }

    @Test fun aChangedProviderLabelIsKeptCurrentWhileTheOwnersChoicesStay() {
        AccountRules.visible("gmail", listOf(a))
        AccountRules.update("ca_1") { it.copy(alias = "Mine") }
        AccountRules.visible("gmail", listOf(ComposioClient.Account("ca_1", "new@home.test")))
        assertEquals("new@home.test", AccountRules.all().getValue("ca_1").label)
        assertEquals("Mine", AccountRules.all().getValue("ca_1").shownName)
    }

    @Test fun brokenStoredTextIsNeverReadAsNoChoices() {
        listOf("not json", "", "{}x", "[]", """{"ca_1":{"k":"WORK","x":tr""")
            .forEach { assertNull(it, AccountRules.parse(it)) }
        assertEquals(emptyMap<String, AccountRules.Rule>(), AccountRules.parse("{}"))
    }

    @Test fun aStrangeValueOfOneAccountIsReadAsTheStricterChoice() {
        val rules = checkNotNull(AccountRules.parse("""{"ca_1":{"k":"?","x":false},""" +
            """"ca_2":{"k":"PERSONAL","x":"no"},"ca_3":{"k":"PERSONAL"},"ca_4":7,"ca_5":{"k":"PERSONAL","x":false}}"""))
        assertEquals(AccountRules.Kind.WORK, rules.getValue("ca_1").kind)
        listOf("ca_2", "ca_3", "ca_4").forEach { assertTrue(it, rules.getValue(it).excluded) }
        assertEquals(AccountRules.Rule(), rules.getValue("ca_5"))
    }
}
