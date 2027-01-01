package org.ecangi.agent.iaaa.composio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AccountRulesTextTest {
    @Test fun brokenStoredTextIsNeverReadAsNoChoices() {
        listOf("not json", "", "{}x", "[]", """{"ca_1":{"k":"WORK","x":tr""")
            .forEach { assertNull(it, AccountRulesText.parse(it)) }
        assertEquals(emptyMap<String, AccountRules.Rule>(), AccountRulesText.parse("{}"))
    }

    @Test fun aStrangeValueOfOneAccountIsReadAsTheStricterChoice() {
        val rules = checkNotNull(AccountRulesText.parse("""{"ca_1":{"k":"?","x":false},""" +
            """"ca_2":{"k":"PERSONAL","x":"no"},"ca_3":{"k":"PERSONAL"},"ca_4":7,"ca_5":{"k":"PERSONAL","x":false}}"""))
        assertEquals(AccountRules.Kind.WORK, rules.getValue("ca_1").kind)
        listOf("ca_2", "ca_3", "ca_4").forEach { assertTrue(it, rules.getValue(it).excluded) }
        assertEquals(AccountRules.Rule(), rules.getValue("ca_5"))
    }

    @Test fun whatIsWrittenIsReadBackTheSame() {
        val rules = mapOf("ca_1" to AccountRules.Rule("gmail", "me", "Home", AccountRules.Kind.WORK, true),
            "ca_2" to AccountRules.Rule("slack"))
        assertEquals(rules, AccountRulesText.parse(AccountRulesText.encode(rules)))
    }

    @Test fun onlyGmailOnTheOtherRouteTakesOverALimit() {
        val work = AccountRules.Rule("gmail", kind = AccountRules.Kind.WORK)
        val rules = mapOf("ca_1" to AccountRules.Rule("gmail"), "ca_2" to AccountRules.Rule("gmail"),
            "ca_direct_1" to AccountRules.Rule("gmail"), "ca_3" to AccountRules.Rule("slack"))
        assertTrue(AccountRulesText.twoRoutes(rules))
        assertTrue(!AccountRulesText.twoRoutes(rules - "ca_direct_1"))
        val next = AccountRulesText.changed(rules, "ca_1", work)
        assertEquals(setOf("ca_1", "ca_direct_1"), next.filterValues { it.kind == AccountRules.Kind.WORK }.keys)
        assertEquals("a name changes nothing else", rules + ("ca_1" to AccountRules.Rule("gmail", alias = "Me")),
            AccountRulesText.changed(rules, "ca_1", AccountRules.Rule("gmail", alias = "Me")))
        assertEquals(AccountRules.Rule(), AccountRulesText.firstMet("ca_9", "slack", next, AccountRules.Rule()))
        assertEquals(AccountRules.Kind.WORK,
            AccountRulesText.firstMet("ca_direct_2", "gmail", next, AccountRules.Rule()).kind)
    }

    @Test fun ofTwoVersionsTheStricterHoldsForEachAccount() {
        val open = AccountRules.Rule("gmail", "me", "Home")
        val shut = open.copy(alias = "", excluded = true)
        val work = open.copy(alias = "", kind = AccountRules.Kind.WORK)
        val joined = AccountRulesText.stricter(mapOf("1" to open, "2" to shut, "3" to open),
            mapOf("1" to work, "2" to open, "4" to shut))
        assertEquals(open.copy(kind = AccountRules.Kind.WORK), joined["1"])
        assertTrue(joined.getValue("2").excluded)
        assertEquals(open, joined["3"])
        assertEquals(shut, joined["4"])
    }
}
