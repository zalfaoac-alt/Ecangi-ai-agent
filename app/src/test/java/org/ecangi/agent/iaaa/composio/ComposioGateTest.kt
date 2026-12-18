package org.ecangi.agent.iaaa.composio

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ComposioGateTest {
    private fun meta(tags: String, instant: String) = JSONObject("""{"tags":$tags,"instant":$instant}""")

    @Test fun onlyAnnotatedNoPriceNonfinancialReadsAreFree() {
        assertEquals(ComposioGate.Tier.READ_ONLY,
            ComposioGate.tier(meta("""["readOnlyHint"]""", """{"supported":false}"""), setOf("documents")))
        assertEquals(ComposioGate.Tier.CONFIRM,
            ComposioGate.tier(meta("""["readOnlyHint","destructiveHint"]""", """{"supported":false}"""),
                setOf("documents")))
        assertEquals(ComposioGate.Tier.CONFIRM,
            ComposioGate.tier(meta("[]", """{"supported":false}"""), setOf("documents")))
    }

    @Test fun financialPricedAndUnknownCostWritesAlwaysEscalate() {
        assertEquals(ComposioGate.Tier.STRICT,
            ComposioGate.tier(meta("""["readOnlyHint"]""", """{"supported":false}"""), setOf("payment-processing")))
        assertEquals(ComposioGate.Tier.STRICT,
            ComposioGate.tier(meta("""["readOnlyHint"]""", """{"supported":true,"price":{"description":"estimate"}}"""),
                setOf("documents")))
        assertEquals(ComposioGate.Tier.STRICT,
            ComposioGate.tier(meta("""["createHint"]""", "null"), setOf("documents")))
        assertFalse(ComposioGate.Tier.STRICT.canRemember)
    }

    @Test fun gmailSendReplyAndOtherMutationsCannotUseReadOrRememberedApproval() {
        for (slug in listOf("GMAIL_SEND_EMAIL", "GMAIL_REPLY_TO_THREAD", "GMAIL_SEND_DRAFT", "GMAIL_FORWARD_MESSAGE")) {
            for (catalog in listOf(ComposioGate.Tier.READ_ONLY, ComposioGate.Tier.CONFIRM, ComposioGate.Tier.STRICT)) {
                val tier = ComposioGate.effectiveTier("gmail", slug, catalog)
                assertEquals(ComposioGate.Tier.STRICT, tier)
                assertFalse(tier.canRemember)
            }
        }
        for (slug in listOf(GmailReadSummary.SLUG, GmailReadSummary.MESSAGE_SLUG, GmailReadSummary.THREAD_SLUG))
            assertEquals(ComposioGate.Tier.READ_ONLY, ComposioGate.effectiveTier("gmail", slug,
                ComposioGate.Tier.READ_ONLY))
        assertEquals(ComposioGate.Tier.HUMAN_ONLY, ComposioGate.effectiveTier("gmail", "GMAIL_SEND_EMAIL",
            ComposioGate.Tier.HUMAN_ONLY))
    }

    @Test fun githubConnectorRemainsReadOnly() {
        assertEquals(ComposioGate.Tier.HUMAN_ONLY,
            ComposioGate.effectiveTier("github", "GITHUB_CREATE_ISSUE", ComposioGate.Tier.CONFIRM))
        assertEquals(ComposioGate.Tier.HUMAN_ONLY,
            ComposioGate.effectiveTier("github", "GITHUB_CREATE_ISSUE", ComposioGate.Tier.STRICT))
        assertEquals(ComposioGate.Tier.READ_ONLY,
            ComposioGate.effectiveTier("github", "GITHUB_GET_ISSUE", ComposioGate.Tier.READ_ONLY))
    }

    @Test fun voiceConfirmationAcceptsOnlyTheOwnersExactArabicYes() {
        assertTrue(ComposioGate.voiceYes(" نعم "))
        assertFalse(ComposioGate.voiceYes("لا، ليس نعم"))
        assertFalse(ComposioGate.voiceYes("«نعم»"))
        assertFalse(ComposioGate.voiceYes(null))
    }

    @Test fun multipleAccountsNeverDefaultOrAcceptAnUnknownId() {
        val accounts = listOf("coup_first", "coup_second")
        assertNull(ComposioGate.chooseAccount(accounts, null))
        assertNull(ComposioGate.chooseAccount(accounts, "coup_third"))
        assertEquals("coup_second", ComposioGate.chooseAccount(accounts, "coup_second"))
        assertEquals("coup_first", ComposioGate.chooseAccount(accounts.take(1), null))
    }
}
