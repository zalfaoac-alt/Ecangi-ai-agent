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

    @Test fun nothingThatChangesAMoneyAppCanRunEvenWithApproval() {
        for (category in listOf("payments", "payment-processing", "banking", "crypto", "shopping-checkout", "ecommerce",
            "billing", "invoicing", "accounting", "finance")) {
            for (tags in listOf("""["createHint"]""", """["updateHint"]""", "[]",
                """["readOnlyHint","destructiveHint"]"""))
                assertEquals("$category $tags", ComposioGate.Tier.HUMAN_ONLY,
                    ComposioGate.tier(meta(tags, """{"supported":false}"""), setOf(category)))
            // A catalog entry that calls a payment "read" does not open it.
            assertEquals(ComposioGate.Tier.HUMAN_ONLY, ComposioGate.tier(
                meta("""["readOnlyHint"]""", "null").put("slug", "STRIPE_CREATE_PAYMENT_INTENT"), setOf(category)))
            assertEquals(ComposioGate.Tier.STRICT, ComposioGate.tier(
                meta("""["readOnlyHint"]""", "null").put("slug", "STRIPE_LIST_PAYMENTS"), setOf(category)))
        }
    }

    @Test fun aPaymentInsideAnyOtherAppIsRefusedToo() {
        for (catalog in listOf(ComposioGate.Tier.CONFIRM, ComposioGate.Tier.STRICT))
            for (slug in listOf("TRAVEL_PAY_BOOKING", "CRM_CREATE_CHECKOUT", "CHAT_REFUND_ORDER", "GAME_BUY_ITEM"))
                assertEquals(slug, ComposioGate.Tier.HUMAN_ONLY, ComposioGate.effectiveTier("other", slug, catalog))
        assertEquals("looking at payments stays possible, with his approval each time", ComposioGate.Tier.STRICT,
            ComposioGate.effectiveTier("stripe", "STRIPE_LIST_PAYMENTS", ComposioGate.Tier.STRICT))
        assertEquals(ComposioGate.Tier.HUMAN_ONLY,
            ComposioGate.effectiveTier("other", "OTHER_GET_AND_PAY_INVOICE", ComposioGate.Tier.STRICT))
        assertEquals(ComposioGate.Tier.CONFIRM,
            ComposioGate.effectiveTier("notion", "NOTION_CREATE_PAGE", ComposioGate.Tier.CONFIRM))
        assertEquals(ComposioGate.Tier.CONFIRM,
            ComposioGate.effectiveTier("notion", "NOTION_UPDATE_PAYLOAD", ComposioGate.Tier.CONFIRM))
        assertEquals(ComposioGate.Tier.READ_ONLY,
            ComposioGate.effectiveTier("other", "OTHER_LIST_PAYMENTS", ComposioGate.Tier.READ_ONLY))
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


    @Test fun multipleAccountsNeverDefaultOrAcceptAnUnknownId() {
        val accounts = listOf("coup_first", "coup_second")
        assertNull(ComposioGate.chooseAccount(accounts, null))
        assertNull(ComposioGate.chooseAccount(accounts, "coup_third"))
        assertEquals("coup_second", ComposioGate.chooseAccount(accounts, "coup_second"))
        assertEquals("coup_first", ComposioGate.chooseAccount(accounts.take(1), null))
    }
}
