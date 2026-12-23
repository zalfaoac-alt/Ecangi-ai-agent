package org.ecangi.agent.iaaa.composio

import org.junit.Assert.assertEquals
import org.junit.Test

class ComposioMailTierTest {
    private fun tier(toolkit: String, slug: String, catalog: ComposioGate.Tier) =
        ComposioGate.effectiveTier(toolkit, slug, catalog)

    @Test fun aChangeInAnyMailAppAsksEveryTimeAndIsNeverRemembered() {
        ComposioGate.MAIL_TOOLKITS.forEach { toolkit ->
            assertEquals(ComposioGate.Tier.STRICT, tier(toolkit, "X_SEND_MAIL", ComposioGate.Tier.CONFIRM))
            assertEquals(ComposioGate.Tier.STRICT, tier(toolkit.uppercase(), "X_DELETE", ComposioGate.Tier.STRICT))
        }
    }

    @Test fun aReadInAnotherMailAppStaysARead() =
        assertEquals(ComposioGate.Tier.READ_ONLY,
            ComposioGate.effectiveTier("outlook", "OUTLOOK_LIST_MESSAGES", ComposioGate.Tier.READ_ONLY))

    @Test fun otherAppsKeepTheirCatalogTier() =
        assertEquals(ComposioGate.Tier.CONFIRM, tier("notion", "NOTION_ADD", ComposioGate.Tier.CONFIRM))
}

class ComposioMailReadTest {
    private fun review(toolkit: String, slug: String, tier: ComposioGate.Tier) =
        ComposioClient.Reviewed("s", slug, toolkit, "a", tier, emptyList(), "v", false)

    @Test fun aMailboxReadAsksOnceWhateverTheReadOperation() {
        val list = ComposioGate.grantSlug(review("gmail", "GMAIL_FETCH_EMAILS", ComposioGate.Tier.READ_ONLY))
        val one = ComposioGate.grantSlug(review("gmail", "GMAIL_FETCH_MESSAGE", ComposioGate.Tier.READ_ONLY))
        assertEquals(list, one)
        assertEquals(list, ComposioGate.grantSlug(review("outlook", "OUTLOOK_LIST", ComposioGate.Tier.READ_ONLY)))
    }

    @Test fun onlyMailReadsAreGatedAndOtherGrantsKeepTheirOperation() {
        assertEquals(false, ComposioGate.readsFreely(review("gmail", "X", ComposioGate.Tier.READ_ONLY)))
        assertEquals(false, ComposioGate.readsFreely(review("Outlook", "X", ComposioGate.Tier.READ_ONLY)))
        assertEquals(true, ComposioGate.readsFreely(review("notion", "X", ComposioGate.Tier.READ_ONLY)))
        assertEquals("NOTION_GET", ComposioGate.grantSlug(review("notion", "NOTION_GET", ComposioGate.Tier.READ_ONLY)))
        assertEquals("GMAIL_SEND", ComposioGate.grantSlug(review("gmail", "GMAIL_SEND", ComposioGate.Tier.STRICT)))
    }
}
