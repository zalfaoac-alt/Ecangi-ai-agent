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
